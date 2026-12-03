package io.xdag.chain.da;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.xdag.chain.ext.CallExt;
import io.xdag.chain.ext.Classified;
import io.xdag.chain.ext.ExtKind;
import io.xdag.chain.l1.InputStatus;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class DaExecTest {

    @Test
    public void missingBytesDoNotAnchor() {
        CallExt call = new CallExt(CallExt.FLAG_ARGS_CHAIN | CallExt.FLAG_DA, id(2), 1, 100L, 0, Bytes.EMPTY,
                Bytes32.repeat((byte) 1), Bytes32.repeat((byte) 2), Bytes32.repeat((byte) 3));
        Classified classified = new Classified(ExtKind.CALL, call, null);
        assertFalse(DaAvailability.executable(classified, hash -> null, 8));
        assertEquals(4, InputStatus.DATA_UNAVAILABLE.code());
        assertTrue(DaAvailability.executable(new Classified(ExtKind.CALL,
                new CallExt(0, id(2), 1, 100L, 0, Bytes.EMPTY, null), null), hash -> null, 8));
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
