/*
 * The MIT License (MIT)
 *
 * Copyright (c) 2020-2030 The XdagJ Developers
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */
package io.xdag.chain.exec;

import static io.xdag.core.XdagField.FieldType.XDAG_FIELD_INPUT;
import static io.xdag.core.XdagField.FieldType.XDAG_FIELD_OUTPUT;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntFunction;

import org.apache.commons.lang3.tuple.Pair;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;

import com.dylibso.chicory.runtime.TrapException;

import io.xdag.chain.anchor.AnchorBody;
import io.xdag.chain.anchor.TriggerList;
import io.xdag.chain.asset.AnchorRecord;
import io.xdag.chain.asset.ClaimProof;
import io.xdag.chain.asset.WithdrawOutbox;
import io.xdag.chain.exec.state.Mmr;
import io.xdag.chain.exec.state.OutboxMap;
import io.xdag.chain.exec.state.WitnessRecorder;
import io.xdag.chain.exec.wasm.ExecResult;
import io.xdag.chain.exec.wasm.GasSchedule;
import io.xdag.chain.exec.wasm.InvalidModuleException;
import io.xdag.chain.exec.wasm.PreparedModule;
import io.xdag.chain.exec.wasm.WasmEngine;
import io.xdag.chain.Sp6;
import io.xdag.chain.da.DaAvailability;
import io.xdag.chain.exec.evm.EvmVm;
import io.xdag.chain.ext.BatchCalls;
import io.xdag.chain.ext.BatchExt;
import io.xdag.chain.ext.CallExt;
import io.xdag.chain.ext.ChainBlockClassifier;
import io.xdag.chain.ext.ChunkChain;
import io.xdag.chain.ext.Classified;
import io.xdag.chain.ext.DeployExt;
import io.xdag.chain.l1.ChainL1Store;
import io.xdag.chain.l1.ChainRecord;
import io.xdag.chain.l1.ContractRecord;
import io.xdag.chain.l1.InputRecord;
import io.xdag.chain.l1.InputStatus;
import io.xdag.chain.exec.state.SparseMerkleTree;
import io.xdag.chain.p2p.ChainRecords;
import io.xdag.chain.p2p.ProofBodies;
import io.xdag.chain.p2p.ProofKind;
import io.xdag.chain.p2p.SnapshotPages;
import io.xdag.chain.p2p.SnapshotSync;
import io.xdag.net.message.chain.ChainSnapshotReplyMessage;
import io.xdag.core.Address;
import io.xdag.core.Block;
import io.xdag.crypto.hash.HashUtils;
import io.xdag.utils.XdagTime;

/**
 * One height of one chain. §7.2: credit the sender, precharge {@code gasLimit × gasPrice}, run the
 * frame, roll the frame back on a trap, then refund the unused gas either way. {@code INVALID_*}
 * inputs credit the value and do not run. Nested frames commit only when they return. Re-entering
 * a contract traps unless that selector is in the {@code xdag.reentrant} section.
 *
 * <p>Each applied seq stores a change-set so {@link #rewindTo} can put a chain back. Only the last
 * {@link #CHANGESET_WINDOW} change-sets are kept. Every {@link #SNAPSHOT_INTERVAL} seqs the full KV
 * is written as snapshot pages, which is how a read older than the window is answered.
 * {@link #setPending} runs unconfirmed calls on a copy and never writes {@code CHAIN_EXEC}. A seq
 * is applied once; {@link #apply} rejects a seq that is not the successor of the head.
 */
public final class ChainExecutor implements ExecHost.Calls {

    public static final int MAX_CALL_DEPTH = 16;
    public static final int CHANGESET_WINDOW = 128;
    public static final int SNAPSHOT_INTERVAL = 64;

    public record Tx(Bytes32 inputHash, ChainInput.Kind kind, ExecStatus forced, Bytes sender, Bytes contract,
            long value, long gasLimit, int selector, byte[] args, byte[] code, List<BatchCalls.Call> batch) {

        public Tx(Bytes32 inputHash, ChainInput.Kind kind, ExecStatus forced, Bytes sender, Bytes contract,
                long value, long gasLimit, int selector, byte[] args, byte[] code) {
            this(inputHash, kind, forced, sender, contract, value, gasLimit, selector, args, code, List.of());
        }
    }

    public record Outcome(int index, Bytes32 inputHash, ExecStatus status, long gasUsed, Bytes32 stateRoot,
            Bytes32 outboxRoot, Bytes32 eventsRoot, Bytes32 commitment, byte[] returnData, List<byte[]> events,
            Bytes32 spentRoot) {

        public Outcome(int index, Bytes32 inputHash, ExecStatus status, long gasUsed, Bytes32 stateRoot,
                Bytes32 outboxRoot, Bytes32 eventsRoot, Bytes32 commitment, byte[] returnData, List<byte[]> events) {
            this(index, inputHash, status, gasUsed, stateRoot, outboxRoot, eventsRoot, commitment, returnData, events,
                    null);
        }
    }

    /** Pushes a receipt onto {@code chain_subscribe}. Null until the RPC feed is attached. */
    private ChainEvents events;

    private final WasmEngine engine;
    private final ChainL1Store l1;
    private final ChainExecStore store;
    private final ChunkChain.RawBlockLookup blocks;
    private final int maxChunks;
    private final InputStreamBuilder inputs;
    private final Map<Bytes, Runtime> chains = new HashMap<>();
    private Runtime current;
    /** Unconfirmed calls, already in apply order. Null means the pending view is the executed head. */
    private Function<Bytes, List<Tx>> pending;
    private long chainActivation = Long.MAX_VALUE;
    private long sp6Activation = Long.MAX_VALUE;
    /** Spent-set rows live under this address so a contract cannot write them. */
    private static final Bytes SPENT = Bytes.wrap(new byte[] {
            (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff,
            (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff,
            (byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff });

    public ChainExecutor(WasmEngine engine, ChainL1Store l1, ChainExecStore store, ChunkChain.RawBlockLookup blocks,
            int maxChunks) {
        this.engine = engine;
        this.l1 = l1;
        this.store = store;
        this.blocks = blocks;
        this.maxChunks = maxChunks;
        this.inputs = new InputStreamBuilder(l1, store);
    }

    ChainExecStore store() {
        return store;
    }

    /** Replaces the pending-call source. The function is invoked on each pending read. */
    public void setPending(Function<Bytes, List<Tx>> pending) {
        this.pending = pending;
    }

    /** SP6 behavior, including DA readiness, starts when {@code seq} is at or above both heights. */
    public void setActivation(long chainActivation, long sp6Activation) {
        this.chainActivation = chainActivation;
        this.sp6Activation = sp6Activation;
    }

    public boolean spent(Bytes chain, byte[] sig) {
        return runtime(chain).world.root().get(SPENT, BatchCalls.spentKey(sig).toArray()) != null;
    }

    /** The tx {@link #step} would run for one confirmed input. Pending collection uses the same path. */
    public Tx txFor(Bytes chain, ChainInput input) {
        ChainRecord record = l1.getChain(chain);
        return resolve(chain, input, record == null ? GasSchedule.MAX_CALL_GAS : record.maxCallGas());
    }

    /** False while a deliverable source outbox, or a DA source body, is not local yet. */
    public boolean ready(Bytes chain, long seq) {
        return inputs.ready(chain, seq) && dataReady(chain, seq);
    }

    /**
     * Pull segment proofs for deliverable marks whose outbox is not local yet. HOLD leaves the
     * store alone. REJECT writes nothing. A verified segment becomes the outbox the next
     * {@link #ready} call sees.
     */
    public void fetchDeliveries(Bytes chain, long seq, SegmentProofs proofs) {
        if (proofs == null || store == null) {
            return;
        }
        for (TriggerList.Item mark : inputs.marks(chain, seq)) {
            AnchorBody body = anchor(mark.attester(), mark.seq());
            if (body == null) {
                continue;
            }
            Bytes32 src = chain32(mark.attester());
            Bytes32 dst = chain32(chain);
            if (store.outboxSize(src, dst, mark.seq()) >= 0 && store.outboxSize(src, dst, body.prevSeq()) >= 0) {
                continue;
            }
            SegmentProofs.Bodies got = proofs.pull(mark.attester(), mark.seq(), chain.toArray(), body.outboxMapRoot());
            if (got == null) {
                continue;
            }
            SegmentIntake.install(store, mark.attester(), chain.toArray(), mark.seq(), body.prevSeq(),
                    body.outboxMapRoot(), got.outbox(), got.segment());
        }
    }

    private AnchorBody anchor(byte[] src, long seq) {
        byte[] raw = l1.getAnchorRaw(Bytes.wrap(src), seq);
        if (raw == null) {
            return null;
        }
        AnchorRecord stored = AnchorRecord.decode(raw);
        if (stored == null || stored.status() == AnchorRecord.Status.VOIDED) {
            return null;
        }
        return AnchorBody.decode(raw);
    }

    /**
     * Install a snapshot of {@code seq} when its rebuilt state root is the anchor's. A pending pull
     * throws. A missing or disagreeing snapshot returns false and leaves no head.
     */
    public boolean bootstrap(Bytes chain, long seq, Bytes32 stateRoot, IntFunction<ChainSnapshotReplyMessage> pages) {
        if (store == null) {
            return false;
        }
        List<SparseMerkleTree.Kv> kvs;
        try {
            kvs = SnapshotSync.gather(pages);
        } catch (IllegalStateException e) {
            throw e;
        } catch (RuntimeException e) {
            return false;
        }
        Bytes32 id = chain32(chain);
        try {
            for (SparseMerkleTree.Kv kv : kvs) {
                store.putState(id, kv.key(), kv.value());
            }
            store.putHead(id, seq, stateRoot);
            chains.remove(chain);
            Runtime rt = runtime(chain);
            return rt.seq == seq && rt.world.rootHash().equals(stateRoot);
        } catch (RuntimeException e) {
            for (SparseMerkleTree.Kv kv : kvs) {
                store.deleteState(id, kv.key());
            }
            store.deleteHead(id);
            chains.remove(chain);
            return false;
        }
    }

    /** Snapshot pages and outbox proofs a subscriber can pull for this chain's applied seq. */
    public void publish(Bytes chain, ChainRecords records, List<Bytes32> dests) {
        if (store == null || records == null || appliedSeq(chain) < 0) {
            return;
        }
        Runtime rt = runtime(chain);
        Bytes32 id = chain32(chain);
        List<SparseMerkleTree.Kv> kvs = new ArrayList<>();
        for (Pair<Bytes32, byte[]> row : store.readState(id)) {
            kvs.add(new SparseMerkleTree.Kv(row.getKey(), row.getValue()));
        }
        records.putSnapshot(id, rt.seq, kvs);
        Set<Bytes32> all = new java.util.LinkedHashSet<>();
        if (dests != null) {
            all.addAll(dests);
        }
        all.addAll(rt.entries.keySet());
        for (Bytes32 dst : all) {
            if (dst.equals(id)) {
                continue;
            }
            List<byte[]> list = rt.entries.getOrDefault(dst, List.of());
            records.putProof(id, rt.seq, ProofKind.OUTBOX_MAP, dst.toArray(),
                    ProofBodies.encodeOutbox(rt.outbox.proof(dst)));
            if (list.isEmpty()) {
                continue;
            }
            Mmr mmr = new Mmr();
            for (byte[] raw : list) {
                mmr.append(HashUtils.sha256(Bytes.wrap(raw)));
            }
            records.putProof(id, rt.seq, ProofKind.SEGMENT, ProofBodies.segmentKey(dst, 0, list.size()),
                    ProofBodies.encodeSegment(dst, 0, list.size(), mmr, list));
            int prev = rt.seq == 0L ? 0 : store.outboxSize(id, dst, rt.seq - 1L);
            if (prev > 0 && prev < list.size()) {
                records.putProof(id, rt.seq, ProofKind.SEGMENT, ProofBodies.segmentKey(dst, prev, list.size()),
                        ProofBodies.encodeSegment(dst, prev, list.size(), mmr, list.subList(prev, list.size())));
            }
        }
    }

    public List<Outcome> step(Bytes chain, long seq, long timestamp) {
        ChainRecord record = l1.getChain(chain);
        if (record == null) {
            throw new IllegalArgumentException("chain");
        }
        if (!ready(chain, seq)) {
            throw new IllegalStateException("outbox");
        }
        List<Tx> txs = new ArrayList<>();
        for (ChainInput input : inputs.inputs(chain, seq)) {
            txs.add(resolve(chain, input, record.maxCallGas()));
        }
        return apply(chain, seq, record.gasPriceNano(), record.maxCallGas(), timestamp, txs);
    }

    public List<Outcome> apply(Bytes chain, long seq, long gasPrice, long maxCallGas, long timestamp, List<Tx> txs) {
        if (seq < 0) {
            throw new IllegalArgumentException("seq");
        }
        Runtime rt = runtime(chain);
        if (rt.seq >= 0 && seq != rt.seq + 1) {
            throw new IllegalStateException("seq " + seq + " after " + rt.seq);
        }
        long prevSeq = rt.seq;
        Bytes32 prevRoot = rt.world.rootHash();
        current = rt;
        List<Outcome> out = new ArrayList<>(txs.size());
        try {
            for (int k = 0; k < txs.size(); k++) {
                out.add(one(rt, chain, seq, gasPrice, maxCallGas, timestamp, k, txs.get(k), true));
            }
            rt.seq = seq;
            flush(rt, chain, seq, out, prevSeq, prevRoot);
            return out;
        } finally {
            current = null;
        }
    }

    /**
     * Drop every seq above {@code seq}. {@code -1} clears the chain. The change-set of each dropped
     * seq must still be in the exec store.
     */
    public void rewindTo(Bytes chain, long seq) {
        if (seq < -1L) {
            throw new IllegalArgumentException("seq");
        }
        Runtime rt = runtime(chain);
        Bytes32 id = chain32(chain);
        while (rt.seq > seq) {
            ExecChangeSet change = ExecChangeSet.decode(store.getChangeSet(id, rt.seq));
            if (change == null) {
                throw new IllegalStateException("changeset " + rt.seq);
            }
            List<Pair<Bytes32, byte[]>> writes = new ArrayList<>(change.state.size());
            java.util.Map<Bytes32, byte[]> preimages = new java.util.HashMap<>();
            for (Pair<Bytes32, byte[]> row : change.state) {
                byte[] value = row.getValue();
                writes.add(Pair.of(row.getKey(), value));
                preimages.put(row.getKey(), value == null ? new byte[0] : value);
            }
            if (!writes.isEmpty()) {
                store.applyState(id, writes);
            }
            rt.world.undo(preimages);
            for (ExecChangeSet.MmrCut cut : change.mmr) {
                List<byte[]> list = rt.entries.computeIfAbsent(cut.dst(), k -> new ArrayList<>());
                while (list.size() > cut.oldSize()) {
                    list.remove(list.size() - 1);
                }
                rebuild(rt, id, cut.dst(), list);
            }
            for (Bytes32 dst : change.sized) {
                store.deleteOutboxSize(id, dst, rt.seq);
            }
            for (int k = 0; k < change.openings; k++) {
                store.deleteOpening(id, rt.seq, k);
            }
            for (Bytes32 hash : change.receipts) {
                store.deleteReceipt(id, hash);
            }
            store.deleteChangeSet(id, rt.seq);
            if (!rt.world.rootHash().equals(change.prevRoot)) {
                throw new IllegalStateException("rewind root");
            }
            if (change.prevSeq < 0L) {
                store.deleteHead(id);
                rt.seq = -1L;
            } else {
                store.putHead(id, change.prevSeq, change.prevRoot);
                rt.seq = change.prevSeq;
            }
        }
    }

    /** Last applied seq, or {@code -1} when this chain has no head. */
    public long appliedSeq(Bytes chain) {
        return runtime(chain).seq;
    }

    public long balance(Bytes chain, byte[] address) {
        return runtime(chain).world.root().balance(address);
    }

    /** Balance after unconfirmed calls. The executed head is unchanged. */
    public long pendingBalance(Bytes chain, byte[] address) {
        return pendingRuntime(chain).world.root().balance(address);
    }

    public byte[] pendingStorage(Bytes chain, Bytes contract, byte[] userKey) {
        return pendingRuntime(chain).world.get(contract, userKey);
    }

    public SparseMerkleTree.Proof pendingProof(Bytes chain, Bytes contract, byte[] userKey) {
        return pendingRuntime(chain).world
                .proof(ChainLedger.smtKey(contract, userKey == null ? new byte[0] : userKey));
    }

    public byte[] pendingQuery(Bytes chain, Bytes contract, int selector, byte[] args) {
        Runtime live = runtime(chain);
        ContractRecord record = l1.getContract(contract);
        if (record != null && live.seq >= 0 && Long.compareUnsigned(record.deployHeight(), live.seq) > 0) {
            return null;
        }
        Runtime rt = pendingRuntime(chain);
        if (!rt.modules.containsKey(contract)) {
            return null;
        }
        current = rt;
        try {
            ExecHost host = host(rt, rt.world.root().child(), contract.toArray(), ChainLedger.address20(null), selector,
                    args == null ? new byte[0] : args, 0L, 0L, 0L, 1, false);
            ExecHost.Result result = run(rt, host, "query", GasSchedule.MAX_CALL_GAS);
            return result.code() == 0 ? result.returnData() : null;
        } finally {
            current = null;
        }
    }

    /** Gas of one discarded call on the pending copy. No pending calls means {@link #estimate}. */
    public long pendingEstimate(Bytes chain, Bytes contract, int selector, byte[] args) {
        Runtime rt = pendingRuntime(chain);
        if (!rt.modules.containsKey(contract)) {
            return 0L;
        }
        current = rt;
        try {
            ExecHost host = host(rt, rt.world.root().child(), contract.toArray(), ChainLedger.address20(null), selector,
                    args == null ? new byte[0] : args, 0L, 0L, 0L, 1, true);
            return run(rt, host, "call", GasSchedule.MAX_CALL_GAS).gas();
        } finally {
            current = null;
        }
    }

    public long feePool(Bytes chain) {
        return runtime(chain).world.root().feePool();
    }

    public Bytes32 stateRoot(Bytes chain) {
        return runtime(chain).world.rootHash();
    }

    public Bytes32 outboxRoot(Bytes chain) {
        return runtime(chain).outbox.root();
    }

    public byte[] storage(Bytes chain, Bytes contract, byte[] userKey) {
        return runtime(chain).world.get(contract, userKey);
    }

    /**
     * Read-only {@code query}. Writes trap. The layer is discarded. {@code null} when the contract
     * has no code loaded or the call traps.
     */
    public byte[] query(Bytes chain, Bytes contract, int selector, byte[] args) {
        Runtime rt = runtime(chain);
        if (!rt.modules.containsKey(contract)) {
            return null;
        }
        current = rt;
        try {
            ExecHost host = host(rt, rt.world.root().child(), contract.toArray(), ChainLedger.address20(null), selector,
                    args, 0L, 0L, 0L, 1, false);
            ExecHost.Result result = run(rt, host, "query", GasSchedule.MAX_CALL_GAS);
            return result.code() == 0 ? result.returnData() : null;
        } finally {
            current = null;
        }
    }

    /**
     * Gas of one discarded {@code call} on the executed head. The layer is not committed. {@code 0}
     * when the contract has no code loaded.
     */
    public long estimate(Bytes chain, Bytes contract, int selector, byte[] args) {
        Runtime rt = runtime(chain);
        if (!rt.modules.containsKey(contract)) {
            return 0L;
        }
        current = rt;
        try {
            ExecHost host = host(rt, rt.world.root().child(), contract.toArray(), ChainLedger.address20(null), selector,
                    args == null ? new byte[0] : args, 0L, 0L, 0L, 1, true);
            return run(rt, host, "call", GasSchedule.MAX_CALL_GAS).gas();
        } finally {
            current = null;
        }
    }

    public SparseMerkleTree.Proof proof(Bytes chain, Bytes contract, byte[] userKey) {
        return runtime(chain).world.proof(ChainLedger.smtKey(contract, userKey == null ? new byte[0] : userKey));
    }

    public byte[] opening(Bytes chain, long seq, long index) {
        return store.getOpening(chain32(chain), seq, index);
    }

    public byte[] receiptByHash(Bytes32 blockHash) {
        return store.findReceipt(blockHash);
    }

    public ChainExecStore.Located locateReceipt(Bytes32 blockHash) {
        return store.locateReceipt(blockHash);
    }

    @Override
    public ExecHost.Result call(ExecHost caller, byte[] contract, int selector, byte[] args, long value) {
        if (caller.depth >= MAX_CALL_DEPTH) {
            return new ExecHost.Result(1, 0L, new byte[0]);
        }
        Bytes target = Bytes.wrap(ChainLedger.address20(contract));
        Set<Integer> marks = current.marks.getOrDefault(target, Set.of());
        if (onStack(current, target) && !marks.contains(selector)) {
            throw new TrapException("reentrant");
        }
        if (value > caller.layer.balance(caller.self)) {
            return new ExecHost.Result(1, 0L, new byte[0]);
        }
        if (!current.modules.containsKey(target)) {
            return new ExecHost.Result(1, 0L, new byte[0]);
        }
        long budget = Math.max(0L, caller.gasLeft());
        ExecHost child = new ExecHost(current.world, caller.layer.child(), this, caller.witness, current.chain,
                target.toArray(), caller.self, selector, args, value, caller.height, caller.timestamp,
                caller.depth + 1, true);
        ExecHost.Result result = run(current, child, "call", budget);
        if (result.code() == 0) {
            child.layer.commit();
            caller.events.addAll(child.events);
            caller.sent.addAll(child.sent);
        }
        return result;
    }

    private Outcome one(Runtime rt, Bytes chain, long seq, long gasPrice, long maxCallGas, long timestamp, int index,
            Tx tx, boolean creditValue) {
        ExecWorld.Layer input = rt.world.root();
        if (tx.kind() == ChainInput.Kind.SYSTEM) {
            return reward(rt, chain, input, index, tx);
        }
        if (creditValue && !credit(input, tx.sender().toArray(), tx.value())) {
            return finish(rt, chain, input, index, tx, ExecStatus.FAILED, 0L, List.of(), new byte[0]);
        }
        if (tx.forced() != null) {
            return finish(rt, chain, input, index, tx, tx.forced(), 0L, List.of(), new byte[0]);
        }
        if (tx.gasLimit() < 0 || tx.gasLimit() > maxCallGas || tx.gasLimit() > GasSchedule.MAX_CALL_GAS
                || gasPrice < 0) {
            return finish(rt, chain, input, index, tx, ExecStatus.FAILED, 0L, List.of(), new byte[0]);
        }
        long precharge;
        try {
            precharge = Math.multiplyExact(tx.gasLimit(), gasPrice);
        } catch (ArithmeticException e) {
            return finish(rt, chain, input, index, tx, ExecStatus.INSUFFICIENT_GAS, 0L, List.of(), new byte[0]);
        }
        if (input.balance(tx.sender().toArray()) < precharge) {
            return finish(rt, chain, input, index, tx, ExecStatus.INSUFFICIENT_GAS, 0L, List.of(), new byte[0]);
        }
        input.setBalance(tx.sender().toArray(), input.balance(tx.sender().toArray()) - precharge);
        if (tx.kind() == ChainInput.Kind.BATCH) {
            return runBatch(rt, chain, input, index, tx, seq, timestamp, gasPrice);
        }
        ChainRecord chainRecord = l1.getChain(chain);
        if (chainRecord != null && chainRecord.vm() == 1) {
            return runEvm(rt, chain, input, index, tx, seq, timestamp, gasPrice);
        }
        if (!install(rt, tx.contract(), tx.code())) {
            input.setBalance(tx.sender().toArray(), input.balance(tx.sender().toArray()) + precharge);
            ExecStatus status = tx.kind() == ChainInput.Kind.DEPLOY ? ExecStatus.INVALID_CODE : ExecStatus.FAILED;
            return finish(rt, chain, input, index, tx, status, 0L, List.of(), new byte[0]);
        }
        String export = tx.kind() == ChainInput.Kind.DEPLOY ? "init"
                : tx.kind() == ChainInput.Kind.MESSAGE ? "recv" : "call";
        WitnessRecorder witness = new WitnessRecorder();
        ExecHost host = new ExecHost(rt.world, input.child(), this, witness, chain, tx.contract().toArray(),
                tx.sender().toArray(), tx.selector(), tx.args(), tx.value(), seq, timestamp, 1, true);
        ExecHost.Result result = run(rt, host, export, tx.gasLimit());
        boolean ok = result.code() == 0;
        if (ok) {
            host.layer.commit();
        }
        long used = Math.min(result.gas(), tx.gasLimit());
        input.setBalance(tx.sender().toArray(),
                input.balance(tx.sender().toArray()) + (tx.gasLimit() - used) * gasPrice);
        input.setFee(input.feePool() + used * gasPrice);
        return finish(rt, chain, input, index, tx, ok ? ExecStatus.OK : ExecStatus.FAILED, used,
                ok ? host.sent : List.of(), ok ? result.returnData() : new byte[0], ok ? host.events : List.of());
    }

    private Outcome finish(Runtime rt, Bytes chain, ExecWorld.Layer input, int index, Tx tx, ExecStatus status,
            long gasUsed, List<ExecHost.Sent> sent, byte[] returnData) {
        return finish(rt, chain, input, index, tx, status, gasUsed, sent, returnData, List.of());
    }

    private Outcome finish(Runtime rt, Bytes chain, ExecWorld.Layer input, int index, Tx tx, ExecStatus status,
            long gasUsed, List<ExecHost.Sent> sent, byte[] returnData, List<byte[]> events) {
        for (ExecHost.Sent s : sent) {
            append(rt, chain, s);
        }
        input.commit();
        Bytes32 state = rt.world.rootHash();
        Bytes32 outbox = rt.outbox.root();
        Bytes32 eventsRoot = eventsRoot(events);
        Bytes32 spentRoot = tx.kind() == ChainInput.Kind.BATCH ? spentRoot(input) : null;
        Bytes32 commitment = spentRoot == null
                ? ProofBodies.commitment(tx.inputHash(), state, outbox, eventsRoot, status.code(), gasUsed)
                : ProofBodies.commitmentWithSpent(tx.inputHash(), state, outbox, eventsRoot, status.code(), gasUsed,
                        spentRoot);
        return new Outcome(index, tx.inputHash(), status, gasUsed, state, outbox, eventsRoot, commitment, returnData,
                events, spentRoot);
    }

    private ExecHost host(Runtime rt, ExecWorld.Layer layer, byte[] self, byte[] payer, int selector, byte[] args,
            long offered, long height, long timestamp, int depth, boolean writes) {
        return new ExecHost(rt.world, layer, this, new WitnessRecorder(), rt.chain, self, payer, selector, args,
                offered, height, timestamp, depth, writes);
    }

    private ExecHost.Result run(Runtime rt, ExecHost host, String export, long gas) {
        Bytes self = Bytes.wrap(host.self);
        if (!rt.modules.containsKey(self)) {
            return new ExecHost.Result(1, 0L, new byte[0]);
        }
        rt.stack.addLast(self);
        try {
            ExecResult result = engine.execute(rt.modules.get(self), export, host, gas);
            if (result.trapped()) {
                return new ExecHost.Result(1, result.gasUsed(), new byte[0]);
            }
            return new ExecHost.Result(0, result.gasUsed(), host.returnData());
        } finally {
            rt.stack.removeLast();
        }
    }

    private boolean install(Runtime rt, Bytes contract, byte[] code) {
        if (rt.modules.containsKey(contract)) {
            return true;
        }
        if (code == null) {
            return false;
        }
        try {
            Set<Integer> marks = ReentrantMarks.selectors(code);
            Bytes32 hash = HashUtils.sha256(Bytes.wrap(code));
            rt.modules.put(contract, engine.prepare(hash, Bytes.wrap(code)));
            rt.marks.put(contract, marks);
            return true;
        } catch (InvalidModuleException | IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean onStack(Runtime rt, Bytes contract) {
        for (Bytes frame : rt.stack) {
            if (frame.equals(contract)) {
                return true;
            }
        }
        return false;
    }

    private static boolean credit(ExecWorld.Layer layer, byte[] address, long value) {
        if (value < 0) {
            return false;
        }
        try {
            layer.setBalance(address, Math.addExact(layer.balance(address), value));
            return true;
        } catch (ArithmeticException e) {
            return false;
        }
    }

    private void append(Runtime rt, Bytes chain, ExecHost.Sent sent) {
        Bytes32 dst = chain32(sent.dst());
        List<byte[]> list = rt.entries.computeIfAbsent(dst, k -> new ArrayList<>());
        rt.mmrBefore.putIfAbsent(dst, list.size());
        byte[] body = WithdrawOutbox.send(chain, sent.dst(), sent.sender(), sent.contract(), sent.selector(),
                sent.args(), sent.value(), sent.height(), list.size());
        list.add(body);
        Mmr mmr = new Mmr();
        for (byte[] entry : list) {
            mmr.append(HashUtils.sha256(Bytes.wrap(entry)));
        }
        rt.outbox.put(dst, mmr.root(), mmr.size());
        rt.dirtyDst.add(dst);
    }

    private static Bytes32 eventsRoot(List<byte[]> events) {
        Mmr mmr = new Mmr();
        for (byte[] event : events) {
            ByteBuffer buf = ByteBuffer.allocate(1 + event.length);
            buf.put((byte) 0x04);
            buf.put(event);
            mmr.append(HashUtils.sha256(Bytes.wrap(buf.array())));
        }
        return mmr.root();
    }

    private Outcome reward(Runtime rt, Bytes chain, ExecWorld.Layer input, int index, Tx tx) {
        long fees = input.feePool();
        if (fees != 0L) {
            try {
                input.setBalance(tx.sender().toArray(), Math.addExact(input.balance(tx.sender().toArray()), fees));
            } catch (ArithmeticException e) {
                return finish(rt, chain, input, index, tx, ExecStatus.FAILED, 0L, List.of(), new byte[0]);
            }
            input.setFee(0L);
        }
        return finish(rt, chain, input, index, tx, ExecStatus.OK, 0L, List.of(), new byte[0]);
    }

    private Tx resolve(Bytes chain, ChainInput input, long maxCallGas) {
        if (input.kind() == ChainInput.Kind.SYSTEM) {
            return new Tx(input.inputHash(), ChainInput.Kind.SYSTEM, null, input.contract(), input.contract(), 0L, 0L,
                    0, new byte[0], null);
        }
        if (input.kind() == ChainInput.Kind.MESSAGE) {
            ChainInput.Message message = input.message();
            if (message == null) {
                return new Tx(input.inputHash(), ChainInput.Kind.MESSAGE, ExecStatus.INVALID_FORMAT, Bytes.wrap(new byte[20]),
                        input.contract(), 0L, 0L, 0, new byte[0], null);
            }
            ContractRecord recorded = l1.getContract(input.contract());
            byte[] code = recorded == null ? null : bytes(l1.getCode(recorded.codeHash()));
            ExecStatus forced = code == null ? ExecStatus.FAILED : forced(input.l1Status());
            return new Tx(input.inputHash(), ChainInput.Kind.MESSAGE, forced, Bytes.wrap(message.sender()),
                    input.contract(), message.value(), maxCallGas, message.selector(), message.args(), code);
        }
        Block block = blocks == null ? null : blocks.get(input.inputHash());
        byte[] sender = new byte[20];
        long value = 0L;
        if (block != null) {
            for (Address in : block.getInputs()) {
                if (in.getIsAddress() && in.getType() == XDAG_FIELD_INPUT) {
                    sender = ChainIdsAddress(in);
                    break;
                }
            }
            for (Address out : block.getOutputs()) {
                if (out.getIsAddress() && out.getType() == XDAG_FIELD_OUTPUT
                        && chain.equals(ChainIdsAddressBytes(out))) {
                    value = Long.parseLong(out.getAmount().toString());
                    break;
                }
            }
        }
        ExecStatus forced = forced(input.l1Status());
        if (block == null) {
            return new Tx(input.inputHash(), input.kind(), ExecStatus.INVALID_FORMAT, Bytes.wrap(sender),
                    input.contract(), value, 0L, 0, new byte[0], null);
        }
        if (forced != null || input.kind() == ChainInput.Kind.OTHER) {
            ExecStatus status = forced == null ? ExecStatus.INVALID_FORMAT : forced;
            return new Tx(input.inputHash(), input.kind(), status, Bytes.wrap(sender), input.contract(), value, 0L, 0,
                    new byte[0], null);
        }
        Classified classified = ChainBlockClassifier.classify(block);
        long minEpoch = XdagTime.getEpoch(block.getTimestamp()) - 1;
        if (input.kind() == ChainInput.Kind.CALL && classified.kind() == io.xdag.chain.ext.ExtKind.CALL
                && classified.isOk()) {
            CallExt call = classified.as(CallExt.class);
            byte[] args = call.argsByChain() ? assemble(call.argsChainHead(), minEpoch) : call.inlineArgs().toArray();
            if (args == null) {
                return new Tx(input.inputHash(), input.kind(), ExecStatus.FAILED, Bytes.wrap(sender), input.contract(),
                        value, 0L, 0, new byte[0], null);
            }
            ContractRecord contract = l1.getContract(input.contract());
            byte[] code = contract == null ? null : bytes(l1.getCode(contract.codeHash()));
            return new Tx(input.inputHash(), input.kind(), code == null ? ExecStatus.FAILED : null, Bytes.wrap(sender),
                    input.contract(), value, call.gasLimit(), call.selector(), args, code);
        }
        if (input.kind() == ChainInput.Kind.BATCH) {
            Classified batchClass = ChainBlockClassifier.classify(block, true);
            if (batchClass.kind() != io.xdag.chain.ext.ExtKind.BATCH || !batchClass.isOk()) {
                return new Tx(input.inputHash(), input.kind(), ExecStatus.INVALID_FORMAT, Bytes.wrap(sender),
                        input.contract(), value, 0L, 0, new byte[0], null);
            }
            BatchExt batch = batchClass.as(BatchExt.class);
            byte[] raw = assemble(batch.callsHead(), minEpoch);
            List<BatchCalls.Call> calls = raw == null ? List.of()
                    : BatchCalls.parse(raw, chain, batch.count(), maxCallGas);
            if (calls.isEmpty()) {
                return new Tx(input.inputHash(), input.kind(), ExecStatus.INVALID_FORMAT, Bytes.wrap(sender),
                        input.contract(), value, 0L, 0, new byte[0], null);
            }
            return new Tx(input.inputHash(), input.kind(), null, Bytes.wrap(sender), input.contract(), value, 0L, 0,
                    new byte[0], null, calls);
        }
        if (input.kind() == ChainInput.Kind.DEPLOY && classified.kind() == io.xdag.chain.ext.ExtKind.DEPLOY
                && classified.isOk()) {
            DeployExt deploy = classified.as(DeployExt.class);
            byte[] args = deploy.argsByChain() ? assemble(deploy.argsChainHead(), minEpoch)
                    : deploy.inlineArgs().toArray();
            if (args == null) {
                return new Tx(input.inputHash(), input.kind(), ExecStatus.FAILED, Bytes.wrap(sender), input.contract(),
                        value, 0L, 0, new byte[0], null);
            }
            byte[] code = bytes(l1.getCode(deploy.codeHash()));
            return new Tx(input.inputHash(), input.kind(), code == null ? ExecStatus.INVALID_CODE : null,
                    Bytes.wrap(sender), input.contract(), value, deploy.gasLimit(), 0, args, code);
        }
        return new Tx(input.inputHash(), input.kind(), ExecStatus.INVALID_FORMAT, Bytes.wrap(sender), input.contract(),
                value, 0L, 0, new byte[0], null);
    }

    private byte[] assemble(Bytes32 head, long minEpoch) {
        if (blocks == null) {
            return null;
        }
        var assembled = ChunkChain.assemble(head, blocks, maxChunks, minEpoch);
        return assembled.isOk() ? assembled.value().toArray() : null;
    }

    private static ExecStatus forced(InputStatus status) {
        return switch (status) {
            case OK -> null;
            case INVALID_FORMAT -> ExecStatus.INVALID_FORMAT;
            case INVALID_FEE -> ExecStatus.INVALID_FEE;
            case CODE_TOO_LARGE -> ExecStatus.CODE_TOO_LARGE;
            case DATA_UNAVAILABLE -> ExecStatus.FAILED;
        };
    }

    private Outcome runBatch(Runtime rt, Bytes chain, ExecWorld.Layer input, int index, Tx tx, long seq, long timestamp,
            long gasPrice) {
        ChainRecord record = l1.getChain(chain);
        long maxCallGas = record == null ? GasSchedule.MAX_CALL_GAS : record.maxCallGas();
        for (BatchCalls.Call call : tx.batch()) {
            if (!call.ok() || call.sender() == null) {
                continue;
            }
            byte[] key = BatchCalls.spentKey(call.sig()).toArray();
            if (input.get(SPENT, key) != null) {
                continue;
            }
            input.put(SPENT, key, tx.inputHash().toArray());
            ContractRecord recorded = l1.getContract(call.contract());
            byte[] code = recorded == null ? null : bytes(l1.getCode(recorded.codeHash()));
            Tx inner = new Tx(tx.inputHash(), ChainInput.Kind.CALL, code == null ? ExecStatus.FAILED : null,
                    call.sender(), call.contract(), call.value(), call.gasLimit(), call.selector(), call.args(), code);
            one(rt, chain, seq, gasPrice, maxCallGas, timestamp, index, inner, false);
        }
        return finish(rt, chain, input, index, tx, ExecStatus.OK, 0L, List.of(), new byte[0]);
    }

    private Outcome runEvm(Runtime rt, Bytes chain, ExecWorld.Layer input, int index, Tx tx, long seq, long timestamp,
            long gasPrice) {
        if (tx.code() == null) {
            input.setBalance(tx.sender().toArray(), input.balance(tx.sender().toArray()) + tx.gasLimit() * gasPrice);
            ExecStatus status = tx.kind() == ChainInput.Kind.DEPLOY ? ExecStatus.INVALID_CODE : ExecStatus.FAILED;
            return finish(rt, chain, input, index, tx, status, 0L, List.of(), new byte[0]);
        }
        ExecWorld.Layer child = input.child();
        EvmVm.Host host = new EvmVm.Host() {
            @Override
            public byte[] storageGet(byte[] account, byte[] key) {
                return child.get(Bytes.wrap(account), key);
            }

            @Override
            public void storagePut(byte[] account, byte[] key, byte[] value) {
                child.put(Bytes.wrap(account), key, value);
            }

            @Override
            public Bytes chainId() {
                return chain;
            }

            @Override
            public long number() {
                return seq;
            }

            @Override
            public long timestamp() {
                return timestamp;
            }

            @Override
            public long gasPrice() {
                return gasPrice;
            }

            @Override
            public Bytes32 blockHash(long n) {
                return Bytes32.ZERO;
            }

            @Override
            public byte[] braidGet(byte[] peer, byte[] key) {
                return null;
            }

            @Override
            public byte[] codeAt(byte[] account) {
                ContractRecord recorded = l1.getContract(Bytes.wrap(account));
                return recorded == null ? new byte[0] : bytes(l1.getCode(recorded.codeHash()));
            }
        };
        byte[] selector = new byte[4];
        int sel = tx.selector();
        selector[0] = (byte) (sel >>> 24);
        selector[1] = (byte) (sel >>> 16);
        selector[2] = (byte) (sel >>> 8);
        selector[3] = (byte) sel;
        byte[] args = tx.args() == null ? new byte[0] : tx.args();
        byte[] data = new byte[4 + args.length];
        System.arraycopy(selector, 0, data, 0, 4);
        System.arraycopy(args, 0, data, 4, args.length);
        EvmVm.Result result = EvmVm.run(tx.code(), data, tx.value(), tx.gasLimit(), tx.sender().toArray(),
                tx.contract().toArray(), host);
        if (result.ok()) {
            child.commit();
        }
        long used = Math.min(result.gasUsed(), tx.gasLimit());
        input.setBalance(tx.sender().toArray(),
                input.balance(tx.sender().toArray()) + (tx.gasLimit() - used) * gasPrice);
        input.setFee(input.feePool() + used * gasPrice);
        return finish(rt, chain, input, index, tx, result.ok() ? ExecStatus.OK : ExecStatus.FAILED, used, List.of(),
                result.ok() ? result.returnData() : new byte[0]);
    }

    private boolean dataReady(Bytes chain, long seq) {
        if (!Sp6.active(seq, chainActivation, sp6Activation) || blocks == null) {
            return true;
        }
        long n = l1.getCallCount(chain, seq);
        if (n > Integer.MAX_VALUE) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            InputRecord record = l1.getInput(chain, seq, i);
            if (record == null) {
                continue;
            }
            Block block = blocks.get(record.blockHash());
            if (block == null) {
                continue;
            }
            if (!DaAvailability.executable(ChainBlockClassifier.classify(block, true), blocks, maxChunks)) {
                return false;
            }
        }
        return true;
    }

    private static Bytes32 spentRoot(ExecWorld.Layer layer) {
        List<ExecWorld.HostView> hits = layer.scan(SPENT, new byte[0], Integer.MAX_VALUE);
        List<byte[]> keys = new ArrayList<>();
        for (ExecWorld.HostView hit : hits) {
            keys.add(hit.key());
        }
        keys.sort((a, b) -> {
            int n = Math.min(a.length, b.length);
            for (int i = 0; i < n; i++) {
                int c = (a[i] & 0xff) - (b[i] & 0xff);
                if (c != 0) {
                    return c;
                }
            }
            return a.length - b.length;
        });
        int size = 0;
        for (byte[] key : keys) {
            size += key.length;
        }
        byte[] raw = new byte[size];
        int o = 0;
        for (byte[] key : keys) {
            System.arraycopy(key, 0, raw, o, key.length);
            o += key.length;
        }
        return HashUtils.sha256(Bytes.wrap(raw));
    }

    private Runtime runtime(Bytes chain) {
        return chains.computeIfAbsent(chain, this::load);
    }

    private Runtime load(Bytes chain) {
        Runtime rt = new Runtime(chain);
        Bytes32 id = chain32(chain);
        ChainExecStore.Head head = store.getHead(id);
        if (head != null) {
            rt.world.load(store.readState(id));
            if (!rt.world.rootHash().equals(head.stateRoot())) {
                throw new IllegalStateException("state root");
            }
            rt.seq = head.seq();
        }
        for (Pair<Bytes32, byte[]> row : store.readMmr(id)) {
            List<byte[]> entries = decodeMmr(row.getValue());
            rt.entries.put(row.getKey(), entries);
            Mmr mmr = new Mmr();
            for (byte[] entry : entries) {
                mmr.append(HashUtils.sha256(Bytes.wrap(entry)));
            }
            rt.outbox.put(row.getKey(), mmr.root(), mmr.size());
        }
        return rt;
    }

    private void flush(Runtime rt, Bytes chain, long seq, List<Outcome> outcomes, long prevSeq, Bytes32 prevRoot) {
        Bytes32 id = chain32(chain);
        List<Pair<Bytes32, byte[]>> preimage = new ArrayList<>();
        for (java.util.Map.Entry<Bytes32, byte[]> entry : rt.world.preimages().entrySet()) {
            byte[] value = entry.getValue();
            preimage.add(Pair.of(entry.getKey(), value == null || value.length == 0 ? null : value));
        }
        List<ExecChangeSet.MmrCut> cuts = new ArrayList<>();
        for (java.util.Map.Entry<Bytes32, Integer> entry : rt.mmrBefore.entrySet()) {
            cuts.add(new ExecChangeSet.MmrCut(entry.getKey(), entry.getValue()));
        }
        List<Bytes32> sized = new ArrayList<>(rt.entries.keySet());
        List<Bytes32> receipts = new ArrayList<>(outcomes.size());
        for (Outcome outcome : outcomes) {
            receipts.add(outcome.inputHash());
        }
        byte[] change = new ExecChangeSet(prevSeq, prevRoot, preimage, cuts, sized, outcomes.size(), receipts).encode();
        List<Pair<Bytes32, byte[]>> writes = new ArrayList<>(rt.world.dirtyPuts());
        for (Bytes32 key : rt.world.dirtyDeletes()) {
            writes.add(Pair.of(key, null));
        }
        if (!writes.isEmpty()) {
            store.applyState(id, writes);
        }
        rt.world.clean();
        rt.mmrBefore.clear();
        store.putHead(id, seq, rt.world.rootHash());
        for (Bytes32 dst : rt.dirtyDst) {
            store.putMmr(id, dst, encodeMmr(rt.entries.get(dst)));
        }
        rt.dirtyDst.clear();
        for (java.util.Map.Entry<Bytes32, List<byte[]>> entry : rt.entries.entrySet()) {
            store.putOutboxSize(id, entry.getKey(), seq, entry.getValue().size());
        }
        store.putChangeSet(id, seq, change);
        for (Outcome outcome : outcomes) {
            store.putOpening(id, seq, outcome.index(), ProofBodies.encodeCommitment(new ProofBodies.Opened(
                    outcome.inputHash(), outcome.stateRoot(), outcome.outboxRoot(), outcome.eventsRoot(),
                    outcome.status().code(), outcome.gasUsed(), outcome.spentRoot())));
            store.putReceipt(id, outcome.inputHash(), receipt(seq, outcome));
            if (events != null) {
                events.onReceipt(chain, seq, outcome.inputHash(), outcome.events());
            }
        }
        if (seq % SNAPSHOT_INTERVAL == 0) {
            writeSnapshot(id, seq);
        }
        if (seq >= CHANGESET_WINDOW) {
            store.deleteChangeSet(id, seq - CHANGESET_WINDOW);
        }
    }

    private void writeSnapshot(Bytes32 id, long seq) {
        List<SparseMerkleTree.Kv> kvs = new ArrayList<>();
        for (Pair<Bytes32, byte[]> row : store.readState(id)) {
            kvs.add(new SparseMerkleTree.Kv(row.getKey(), row.getValue()));
        }
        List<byte[]> pages = SnapshotPages.split(kvs, SnapshotSync.DEFAULT_MAX_BYTES);
        for (int page = 0; page < pages.size(); page++) {
            store.putSnapshotPage(id, seq, page, pages.get(page));
        }
    }

    public void setEvents(ChainEvents events) {
        this.events = events;
    }

    /**
     * Storage, balance and proofs at {@code seq}. {@code seq} equal to the head is the live world.
     * An earlier seq undoes change-sets on a copy and does not write the store or the live world.
     */
    public long balanceAt(Bytes chain, long seq, byte[] address) {
        return worldAt(chain, seq).root().balance(address);
    }

    public byte[] storageAt(Bytes chain, long seq, Bytes contract, byte[] userKey) {
        return worldAt(chain, seq).get(contract, userKey);
    }

    public SparseMerkleTree.Proof proofAt(Bytes chain, long seq, Bytes contract, byte[] userKey) {
        return worldAt(chain, seq).proof(ChainLedger.smtKey(contract, userKey == null ? new byte[0] : userKey));
    }

    public byte[] queryAt(Bytes chain, long seq, Bytes contract, int selector, byte[] args) {
        ContractRecord record = l1.getContract(contract);
        if (record != null && Long.compareUnsigned(record.deployHeight(), seq) > 0) {
            return null;
        }
        Runtime rt = runtime(chain);
        if (seq == rt.seq) {
            return query(chain, contract, selector, args);
        }
        ExecWorld copy = worldAt(chain, seq);
        if (!rt.modules.containsKey(contract)) {
            return null;
        }
        current = rt;
        try {
            ExecHost host = new ExecHost(copy, copy.root().child(), this, new WitnessRecorder(), rt.chain,
                    contract.toArray(), ChainLedger.address20(null), selector, args == null ? new byte[0] : args, 0L,
                    0L, 0L, 1, false);
            ExecHost.Result result = run(rt, host, "query", GasSchedule.MAX_CALL_GAS);
            return result.code() == 0 ? result.returnData() : null;
        } finally {
            current = null;
        }
    }

    /**
     * Version-1 {@link ClaimProof} for outbox entry {@code index} at {@code seq}. {@code dst} null
     * is accepted only when one destination's outbox is long enough.
     */
    public byte[] claimProof(Bytes chain, long seq, long index, Bytes dst) {
        if (index < 0 || index > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("index");
        }
        Bytes32 id = chain32(chain);
        Bytes32 dst32 = dst == null ? onlyDest(id, seq, (int) index) : chain32(dst);
        int size = store.outboxSize(id, dst32, seq);
        byte[] blob = store.getMmr(id, dst32);
        if (blob == null || size < 0 || index >= size) {
            throw new IllegalArgumentException("index");
        }
        List<byte[]> entries = decodeMmr(blob);
        if (index >= entries.size()) {
            throw new IllegalArgumentException("index");
        }
        OutboxMap map = outboxAt(id, seq);
        SparseMerkleTree.Proof smt = map.proof(dst32);
        Mmr mmr = mmrOf(entries.subList(0, size));
        return ClaimProof.encode(dst32.slice(12, 20).toArray(), smt, mmr.proof((int) index), entries.get((int) index));
    }

    private ExecWorld worldAt(Bytes chain, long seq) {
        Runtime rt = runtime(chain);
        if (seq == rt.seq) {
            return rt.world;
        }
        if (seq < 0 || seq > rt.seq) {
            throw new IllegalArgumentException("seq");
        }
        Bytes32 id = chain32(chain);
        if (!changesCover(id, rt.seq, seq)) {
            ExecWorld snap = snapshotWorld(id, seq);
            if (snap == null) {
                throw new IllegalStateException("changeset " + seq);
            }
            return snap;
        }
        ExecWorld copy = new ExecWorld();
        copy.load(store.readState(id));
        long cursor = rt.seq;
        while (cursor > seq) {
            ExecChangeSet change = ExecChangeSet.decode(store.getChangeSet(id, cursor));
            if (change == null) {
                throw new IllegalStateException("changeset " + cursor);
            }
            java.util.Map<Bytes32, byte[]> preimages = new java.util.HashMap<>();
            for (Pair<Bytes32, byte[]> row : change.state) {
                byte[] value = row.getValue();
                preimages.put(row.getKey(), value == null ? new byte[0] : value);
            }
            copy.undo(preimages);
            if (!copy.rootHash().equals(change.prevRoot)) {
                throw new IllegalStateException("view root");
            }
            cursor = change.prevSeq;
        }
        if (cursor != seq) {
            throw new IllegalStateException("view");
        }
        return copy;
    }

    private boolean changesCover(Bytes32 id, long head, long seq) {
        for (long cursor = head; cursor > seq; cursor--) {
            if (store.getChangeSet(id, cursor) == null) {
                return false;
            }
        }
        return true;
    }

    /** The snapshot written at {@code seq}, or null when this seq has no page. */
    private ExecWorld snapshotWorld(Bytes32 id, long seq) {
        byte[] first = store.getSnapshotPage(id, seq, 0);
        if (first == null) {
            return null;
        }
        List<Pair<Bytes32, byte[]>> rows = new ArrayList<>();
        for (int page = 0;; page++) {
            byte[] raw = page == 0 ? first : store.getSnapshotPage(id, seq, page);
            if (raw == null) {
                break;
            }
            for (SparseMerkleTree.Kv kv : SnapshotPages.decode(raw)) {
                rows.add(Pair.of(kv.key(), kv.value()));
            }
        }
        ExecWorld copy = new ExecWorld();
        copy.load(rows);
        return copy;
    }

    private List<Tx> pendingCalls(Bytes chain) {
        if (pending == null) {
            return List.of();
        }
        List<Tx> got = pending.apply(chain);
        return got == null ? List.of() : got;
    }

    /**
     * Executed head, or a copy with {@link #pending} applied. The copy is discarded by the caller.
     * An empty pending list returns the live runtime and must only be read.
     */
    private Runtime pendingRuntime(Bytes chain) {
        Runtime live = runtime(chain);
        List<Tx> extra = pendingCalls(chain);
        if (extra.isEmpty()) {
            return live;
        }
        Runtime rt = fork(live);
        ChainRecord record = l1.getChain(chain);
        long price = record == null ? 0L : record.gasPriceNano();
        long cap = record == null ? GasSchedule.MAX_CALL_GAS : record.maxCallGas();
        long seq = live.seq < 0 ? 0L : live.seq;
        current = rt;
        try {
            for (int k = 0; k < extra.size(); k++) {
                one(rt, chain, seq, price, cap, 0L, k, extra.get(k), true);
            }
            return rt;
        } finally {
            current = null;
        }
    }

    private Runtime fork(Runtime live) {
        Runtime rt = new Runtime(live.chain);
        rt.seq = live.seq;
        rt.world.load(store.readState(chain32(live.chain)));
        rt.modules.putAll(live.modules);
        rt.marks.putAll(live.marks);
        for (java.util.Map.Entry<Bytes32, List<byte[]>> entry : live.entries.entrySet()) {
            List<byte[]> copy = new ArrayList<>(entry.getValue());
            rt.entries.put(entry.getKey(), copy);
            Mmr mmr = new Mmr();
            for (byte[] row : copy) {
                mmr.append(HashUtils.sha256(Bytes.wrap(row)));
            }
            rt.outbox.put(entry.getKey(), mmr.root(), mmr.size());
        }
        return rt;
    }

    private Bytes32 onlyDest(Bytes32 chain, long seq, int index) {
        Bytes32 found = null;
        for (Pair<Bytes32, byte[]> row : store.mmrBlobs(chain)) {
            if (store.outboxSize(chain, row.getKey(), seq) > index) {
                if (found != null) {
                    throw new IllegalArgumentException("dst");
                }
                found = row.getKey();
            }
        }
        if (found == null) {
            throw new IllegalArgumentException("dst");
        }
        return found;
    }

    private OutboxMap outboxAt(Bytes32 chain, long seq) {
        OutboxMap map = new OutboxMap();
        for (Pair<Bytes32, byte[]> row : store.mmrBlobs(chain)) {
            int size = store.outboxSize(chain, row.getKey(), seq);
            if (size <= 0) {
                continue;
            }
            List<byte[]> entries = decodeMmr(row.getValue());
            if (entries.size() < size) {
                throw new IllegalStateException("mmr");
            }
            Mmr mmr = mmrOf(entries.subList(0, size));
            map.put(row.getKey(), mmr.root(), size);
        }
        return map;
    }

    private static Mmr mmrOf(List<byte[]> entries) {
        Mmr mmr = new Mmr();
        for (byte[] entry : entries) {
            mmr.append(HashUtils.sha256(Bytes.wrap(entry)));
        }
        return mmr;
    }

    private void rebuild(Runtime rt, Bytes32 chain, Bytes32 dst, List<byte[]> list) {
        Mmr mmr = new Mmr();
        for (byte[] entry : list) {
            mmr.append(HashUtils.sha256(Bytes.wrap(entry)));
        }
        rt.outbox.put(dst, mmr.root(), mmr.size());
        store.putMmr(chain, dst, encodeMmr(list));
    }

    private static byte[] receipt(long seq, Outcome outcome) {
        byte[] ret = outcome.returnData() == null ? new byte[0] : outcome.returnData();
        List<byte[]> ev = outcome.events() == null ? List.of() : outcome.events();
        int size = 1 + Long.BYTES + Bytes32.SIZE + Integer.BYTES + ret.length + Long.BYTES + Integer.BYTES;
        for (byte[] event : ev) {
            size += Integer.BYTES + event.length;
        }
        ByteBuffer buf = ByteBuffer.allocate(size);
        buf.put((byte) outcome.status().code());
        buf.putLong(outcome.gasUsed());
        buf.put(outcome.commitment().toArray());
        buf.putInt(ret.length);
        buf.put(ret);
        buf.putLong(seq);
        buf.putInt(ev.size());
        for (byte[] event : ev) {
            buf.putInt(event.length);
            buf.put(event);
        }
        return buf.array();
    }

    public static byte[] encodeMmr(List<byte[]> entries) {
        int size = Integer.BYTES;
        for (byte[] entry : entries) {
            size += Integer.BYTES + entry.length;
        }
        ByteBuffer buf = ByteBuffer.allocate(size);
        buf.putInt(entries.size());
        for (byte[] entry : entries) {
            buf.putInt(entry.length);
            buf.put(entry);
        }
        return buf.array();
    }

    public static int mmrCount(byte[] blob) {
        if (blob == null || blob.length < Integer.BYTES) {
            return 0;
        }
        int n = ByteBuffer.wrap(blob).getInt();
        return n < 0 ? 0 : n;
    }

    public static List<byte[]> decodeMmr(byte[] blob) {
        ByteBuffer buf = ByteBuffer.wrap(blob);
        if (buf.remaining() < Integer.BYTES) {
            throw new IllegalStateException("mmr");
        }
        int n = buf.getInt();
        if (n < 0) {
            throw new IllegalStateException("mmr");
        }
        List<byte[]> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (buf.remaining() < Integer.BYTES) {
                throw new IllegalStateException("mmr");
            }
            int len = buf.getInt();
            if (len < 0 || len > buf.remaining()) {
                throw new IllegalStateException("mmr");
            }
            byte[] entry = new byte[len];
            buf.get(entry);
            out.add(entry);
        }
        return out;
    }

    public static Bytes32 chain32(Bytes chain) {
        return chain32(chain.toArray());
    }

    public static Bytes32 chain32(byte[] raw) {
        byte[] out = new byte[32];
        byte[] address = ChainLedger.address20(raw);
        System.arraycopy(address, 0, out, 12, 20);
        return Bytes32.wrap(out);
    }

    private static byte[] ChainIdsAddress(Address address) {
        return io.xdag.chain.l1.ChainIds.address20(address).toArray();
    }

    private static Bytes ChainIdsAddressBytes(Address address) {
        return io.xdag.chain.l1.ChainIds.address20(address);
    }

    private static byte[] bytes(Bytes value) {
        return value == null ? null : value.toArray();
    }

    private static final class Runtime {
        final Bytes chain;
        final ExecWorld world = new ExecWorld();
        final OutboxMap outbox = new OutboxMap();
        final Map<Bytes32, List<byte[]>> entries = new HashMap<>();
        final Map<Bytes32, Integer> mmrBefore = new HashMap<>();
        final Set<Bytes32> dirtyDst = new java.util.HashSet<>();
        final Map<Bytes, PreparedModule> modules = new HashMap<>();
        final Map<Bytes, Set<Integer>> marks = new HashMap<>();
        final ArrayDeque<Bytes> stack = new ArrayDeque<>();
        long seq = -1L;

        Runtime(Bytes chain) {
            this.chain = chain;
        }
    }
}
