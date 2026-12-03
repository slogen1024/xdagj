package io.xdag.chain.exec;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.xdag.chain.InMemoryKVSource;
import io.xdag.chain.exec.wasm.ChicoryEngine;
import io.xdag.chain.ext.BatchCalls;
import io.xdag.chain.l1.ChainL1Store;
import io.xdag.crypto.exception.CryptoException;
import io.xdag.crypto.keys.ECKeyPair;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class BatchReplayTest {

    @Test
    public void rewindSpendsAgain() throws CryptoException {
        ECKeyPair key = ECKeyPair.generate();
        Bytes chain = id(1);
        Bytes contract = id(2);
        byte[] sig = BatchCalls.sign(key, chain, contract, 1, 0L, 1L, new byte[0]);
        BatchCalls.Call call = BatchCalls.recover(chain, sig, contract, 1, 0L, 1L, new byte[0], 1000L);
        assertTrue(call.ok());
        ChainExecutor exec = new ChainExecutor(ChicoryEngine.interpreter(), new ChainL1Store(new InMemoryKVSource()),
                new ChainExecStore(new InMemoryKVSource()), null, 16);
        ChainExecutor.Tx tx = new ChainExecutor.Tx(Bytes32.ZERO, ChainInput.Kind.BATCH, null, call.sender(), chain, 0L,
                0L, 0, new byte[0], null, List.of(call));
        exec.apply(chain, 0L, 1L, 1000L, 0L, List.of(tx));
        assertTrue(exec.spent(chain, sig));
        exec.apply(chain, 1L, 1L, 1000L, 0L, List.of(tx));
        assertTrue(exec.spent(chain, sig));
        exec.rewindTo(chain, -1L);
        assertFalse(exec.spent(chain, sig));
        exec.apply(chain, 0L, 1L, 1000L, 0L, List.of(tx));
        assertTrue(exec.spent(chain, sig));
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
