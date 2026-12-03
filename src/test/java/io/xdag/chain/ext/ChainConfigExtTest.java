package io.xdag.chain.ext;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class ChainConfigExtTest {

    @Test
    public void tailZeroBeforeSp6() {
        ChainConfigExt ext = new ChainConfigExt(9L, 1L, 100L);
        byte[] encoded = ext.encode().toArray();
        byte[] tail = new byte[16];
        System.arraycopy(encoded, 16, tail, 0, 16);
        assertArrayEquals(new byte[16], tail);
        ExtResult<ChainConfigExt> v1 = ChainConfigExt.decode(ext.encode());
        assertTrue(v1.isOk());
        assertEquals(0, v1.value().vm());
        assertEquals(0, v1.value().order());
        encoded[16] = 1;
        ExtResult<ChainConfigExt> rejected = ChainConfigExt.decode(Bytes32.wrap(encoded));
        assertFalse(rejected.isOk());
        assertEquals(ExtError.RESERVED_NONZERO, rejected.error());
        ExtResult<ChainConfigExt> sp6 = ChainConfigExt.decode(Bytes32.wrap(encoded), true);
        assertTrue(sp6.isOk());
        assertEquals(ChainConfigExt.VM_EVM, sp6.value().vm());
        encoded[20] = 1;
        assertFalse(ChainConfigExt.decode(Bytes32.wrap(encoded), true).isOk());
    }
}
