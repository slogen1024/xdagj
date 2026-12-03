package io.xdag.chain.exec.evm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import io.xdag.chain.ext.ExtCodec;
import io.xdag.crypto.hash.HashUtils;
import java.nio.charset.StandardCharsets;
import org.apache.tuweni.bytes.Bytes;
import org.junit.Test;

public class EvmAddressTest {

    @Test
    public void createUsesSha256() {
        Bytes chain = id(1);
        Bytes sender = id(2);
        byte[] nonce = new byte[8];
        ExtCodec.putU64(nonce, 0, 7L);
        byte[] prefix = "xdag-evm-create".getBytes(StandardCharsets.US_ASCII);
        byte[] raw = new byte[prefix.length + 20 + 20 + 8];
        System.arraycopy(prefix, 0, raw, 0, prefix.length);
        System.arraycopy(chain.toArray(), 0, raw, prefix.length, 20);
        System.arraycopy(sender.toArray(), 0, raw, prefix.length + 20, 20);
        System.arraycopy(nonce, 0, raw, prefix.length + 40, 8);
        Bytes expect = HashUtils.sha256(Bytes.wrap(raw)).slice(0, 20);
        assertEquals(expect, EvmAddress.create(chain, sender, 7L));
        assertFalse(expect.equals(HashUtils.keccak256(Bytes.wrap(raw)).slice(0, 20)));
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
