package io.xdag.chain.exec;

import static org.junit.Assert.assertEquals;

import io.xdag.chain.InMemoryKVSource;
import io.xdag.chain.ext.ExtKind;
import io.xdag.chain.l1.ChainL1Batch;
import io.xdag.chain.l1.ChainL1Store;
import io.xdag.chain.l1.ChainRecord;
import io.xdag.chain.l1.InputRecord;
import io.xdag.chain.l1.InputStatus;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class OrderTest {

    @Test
    public void hashSortDoesNotPassDeploy() {
        Bytes chain = id(1);
        Bytes contract = id(2);
        ChainL1Store l1 = new ChainL1Store(new InMemoryKVSource());
        ChainL1Batch batch = new ChainL1Batch();
        batch.putChain(chain, new ChainRecord(0L, Bytes32.ZERO, 1L, 1L, 1000L, 0L, 0, 1));
        batch.putInput(chain, 1L, 0L, new InputRecord(Bytes32.repeat((byte) 9), ExtKind.CALL, InputStatus.OK, contract));
        batch.putInput(chain, 1L, 1L, new InputRecord(Bytes32.repeat((byte) 4), ExtKind.DEPLOY, InputStatus.OK, contract));
        batch.putInput(chain, 1L, 2L, new InputRecord(Bytes32.repeat((byte) 1), ExtKind.CALL, InputStatus.OK, contract));
        batch.putInput(chain, 1L, 3L, new InputRecord(Bytes32.repeat((byte) 2), ExtKind.BATCH, InputStatus.OK, contract));
        batch.putCallCount(chain, 1L, 4L);
        l1.commit(batch);
        List<ChainInput> inputs = new InputStreamBuilder(l1).inputs(chain, 1L);
        assertEquals(ChainInput.Kind.DEPLOY, inputs.get(0).kind());
        assertEquals(Bytes32.repeat((byte) 1), inputs.get(1).inputHash());
        assertEquals(Bytes32.repeat((byte) 2), inputs.get(2).inputHash());
        assertEquals(ChainInput.Kind.BATCH, inputs.get(2).kind());
        assertEquals(Bytes32.repeat((byte) 9), inputs.get(3).inputHash());
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
