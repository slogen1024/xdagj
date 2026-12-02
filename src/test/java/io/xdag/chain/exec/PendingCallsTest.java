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

import static io.xdag.config.Constants.BI_APPLIED;
import static io.xdag.config.Constants.BI_MAIN;
import static io.xdag.core.XdagField.FieldType.XDAG_FIELD_OUT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.apache.tuweni.units.bigints.UInt64;
import org.junit.Test;

import io.xdag.chain.InMemoryKVSource;
import io.xdag.chain.ext.ChainBlockBuilder;
import io.xdag.chain.ext.ChainBlockClassifierTest;
import io.xdag.chain.l1.ChainL1Batch;
import io.xdag.chain.l1.ChainL1Store;
import io.xdag.chain.l1.ChainRecord;
import io.xdag.chain.l1.ContractRecord;
import io.xdag.chain.l1.InputStatus;
import io.xdag.config.Config;
import io.xdag.config.DevnetConfig;
import io.xdag.core.Address;
import io.xdag.core.Block;
import io.xdag.core.XAmount;
import io.xdag.core.XUnit;
import io.xdag.crypto.SampleKeys;
import io.xdag.crypto.keys.ECKeyPair;

public class PendingCallsTest {

    private static final long TS = 0x16a00000000L;
    private static final Config CONFIG = new DevnetConfig();
    private static final ECKeyPair SENDER = ECKeyPair.fromPrivateKey(SampleKeys.SRIVATE_KEY);

    @Test
    public void theWalkVisitsLinksBeforeTheBlockAndStopsAtMain() {
        Block child = plain(List.of());
        Block parent = plain(List.of(new Address(child.getHashLow(), XDAG_FIELD_OUT, false)));
        Map<Bytes32, Block> dag = new HashMap<>();
        dag.put(child.getHashLow(), child);
        List<Block> order = PendingCalls.dfs(parent, dag::get);
        assertEquals(List.of(child, parent), order);

        child.getInfo().flags |= BI_MAIN;
        assertEquals(List.of(parent), PendingCalls.dfs(parent, dag::get));
        parent.getInfo().flags |= BI_APPLIED;
        assertTrue(PendingCalls.dfs(parent, dag::get).isEmpty());
        assertTrue(PendingCalls.dfs(null, dag::get).isEmpty());

        byte[] mark = new byte[32];
        mark[31] = 1;
        Bytes32 marker = Bytes32.wrap(mark);
        Block again = plain(List.of(new Address(marker, XDAG_FIELD_OUT, false)));
        Block back = plain(List.of(new Address(again.getHashLow(), XDAG_FIELD_OUT, false)));
        dag.put(marker, back);
        dag.put(again.getHashLow(), again);
        assertEquals(2, PendingCalls.dfs(again, dag::get).size());
    }

    @Test
    public void aCallIsKeptOnlyWhenItPaysTheChainThatOwnsTheContract() {
        Bytes chain = id(1);
        Bytes other = id(2);
        Bytes contract = id(3);
        ChainL1Store store = new ChainL1Store(new InMemoryKVSource());
        store.start();
        ChainL1Batch batch = new ChainL1Batch();
        batch.putChain(chain, new ChainRecord(1L, Bytes32.ZERO, 1L, 0L, 1_000_000L, 1L));
        batch.putChain(other, new ChainRecord(1L, Bytes32.ZERO, 1L, 0L, 1_000_000L, 0L));
        batch.putContract(contract, new ContractRecord(chain, Bytes32.ZERO, 1L, Bytes32.ZERO));
        store.commit(batch);

        Block call = ChainBlockBuilder.call(CONFIG, TS, SENDER, UInt64.ONE, chain, contract, 1, 100L,
                XAmount.of(1, XUnit.XDAG), XAmount.of(100, XUnit.MILLI_XDAG), Bytes.of((byte) 1)).value().block();
        Block foreign = ChainBlockBuilder.call(CONFIG, TS, SENDER, UInt64.valueOf(2), other, contract, 1, 100L,
                XAmount.of(1, XUnit.XDAG), XAmount.of(100, XUnit.MILLI_XDAG), Bytes.of((byte) 1)).value().block();
        Block plain = plain(List.of());
        List<ChainInput> kept = PendingCalls.calls(chain, List.of(plain, foreign, call), store, null, 8,
                XAmount.of(1, XUnit.MILLI_XDAG));
        assertEquals(1, kept.size());
        assertEquals(0, kept.get(0).index());
        assertEquals(ChainInput.Kind.CALL, kept.get(0).kind());
        assertEquals(InputStatus.OK, kept.get(0).l1Status());
        assertEquals(contract, kept.get(0).contract());
        assertEquals(call.getHash(), kept.get(0).inputHash());
    }

    private static Block plain(List<Address> links) {
        return ChainBlockClassifierTest.extBlock(CONFIG, List.of(), links);
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
