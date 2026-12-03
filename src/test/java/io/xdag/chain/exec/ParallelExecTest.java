package io.xdag.chain.exec;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.xdag.chain.InMemoryKVSource;
import io.xdag.chain.exec.wasm.ChicoryEngine;
import io.xdag.chain.l1.ChainL1Batch;
import io.xdag.chain.l1.ChainL1Store;
import io.xdag.chain.l1.ChainRecord;
import io.xdag.chain.p2p.ChainSubscriptions;
import java.util.List;
import java.util.Set;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class ParallelExecTest {

    @Test
    public void matchesSerialLoop() {
        Bytes zero = id(1);
        Bytes other = id(2);
        Bytes third = id(3);
        ExecSchedule.Wave wave = ExecSchedule.wave(List.of(zero, other, third), Set.of(zero), Set.of());
        assertEquals(List.of(other, third), wave.parallel());
        assertEquals(List.of(zero), wave.serial());
        ChainL1Store l1a = chains();
        ChainL1Store l1b = chains();
        ChainExecStore sa = new ChainExecStore(new InMemoryKVSource());
        ChainExecStore sb = new ChainExecStore(new InMemoryKVSource());
        ChainExecDriver serial = new ChainExecDriver(executor(l1a, sa), ChainSubscriptions.all(), l1a, 16L, 1);
        ChainExecDriver parallel = new ChainExecDriver(executor(l1b, sb), ChainSubscriptions.all(), l1b, 16L, 2);
        serial.onSetMainEnd(0L, height -> 0L);
        parallel.onSetMainEnd(0L, height -> 0L);
        for (Bytes chain : List.of(zero, other, third)) {
            Bytes32 id = ChainExecutor.chain32(chain);
            assertArrayEquals(sa.getChangeSet(id, 0L), sb.getChangeSet(id, 0L));
            assertEquals(serial.executor().appliedSeq(chain), parallel.executor().appliedSeq(chain));
        }
        assertTrue(serial.executor().appliedSeq(zero) == 0L);
    }

    private static ChainExecutor executor(ChainL1Store l1, ChainExecStore store) {
        return new ChainExecutor(ChicoryEngine.interpreter(), l1, store, null, 16);
    }

    private static ChainL1Store chains() {
        ChainL1Store l1 = new ChainL1Store(new InMemoryKVSource());
        ChainL1Batch batch = new ChainL1Batch();
        batch.putChain(id(1), new ChainRecord(0L, Bytes32.ZERO, 1L, 0L, 1000L, 0L));
        batch.putChain(id(2), new ChainRecord(0L, Bytes32.ZERO, 1L, 1L, 1000L, 0L));
        batch.putChain(id(3), new ChainRecord(0L, Bytes32.ZERO, 1L, 1L, 1000L, 0L));
        l1.commit(batch);
        return l1;
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
