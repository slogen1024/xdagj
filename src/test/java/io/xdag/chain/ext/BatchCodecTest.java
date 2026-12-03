package io.xdag.chain.ext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.xdag.crypto.exception.CryptoException;
import io.xdag.crypto.keys.ECKeyPair;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.junit.Test;

public class BatchCodecTest {

    @Test
    public void emptyCallIs102Bytes() throws CryptoException {
        ECKeyPair key = ECKeyPair.generate();
        Bytes chain = id(1);
        Bytes contract = id(2);
        byte[] sig = BatchCalls.sign(key, chain, contract, 7, 0L, 100L, new byte[0]);
        byte[] record = record(sig, contract, 7, 0L, 100L, new byte[0]);
        assertEquals(102, record.length);
        List<BatchCalls.Call> calls = BatchCalls.parse(record, chain, 1, 1000L);
        assertEquals(1, calls.size());
        assertTrue(calls.get(0).ok());
        assertEquals(key.toAddress(), calls.get(0).sender());
    }

    @Test
    public void highSRejected() throws CryptoException {
        ECKeyPair key = ECKeyPair.generate();
        Bytes chain = id(1);
        Bytes contract = id(2);
        byte[] good = BatchCalls.sign(key, chain, contract, 1, 0L, 10L, new byte[0]);
        byte[] bad = BatchCalls.sign(key, chain, contract, 2, 0L, 10L, new byte[0]);
        BigInteger n = new BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16);
        BigInteger s = new BigInteger(1, Arrays.copyOfRange(bad, 32, 64));
        byte[] flipped = n.subtract(s).toByteArray();
        byte[] sBytes = new byte[32];
        System.arraycopy(flipped, Math.max(0, flipped.length - 32), sBytes, 32 - Math.min(32, flipped.length),
                Math.min(32, flipped.length));
        System.arraycopy(sBytes, 0, bad, 32, 32);
        byte[] raw = new byte[204];
        System.arraycopy(record(bad, contract, 2, 0L, 10L, new byte[0]), 0, raw, 0, 102);
        System.arraycopy(record(good, contract, 1, 0L, 10L, new byte[0]), 0, raw, 102, 102);
        List<BatchCalls.Call> calls = BatchCalls.parse(raw, chain, 2, 1000L);
        assertEquals(2, calls.size());
        assertFalse(calls.get(0).ok());
        assertTrue(calls.get(1).ok());
    }

    private static byte[] record(byte[] sig, Bytes contract, int selector, long value, long gas, byte[] args) {
        byte[] out = new byte[BatchCalls.HEADER + args.length];
        System.arraycopy(sig, 0, out, 0, 64);
        System.arraycopy(contract.toArray(), 0, out, 64, 20);
        ExtCodec.putU32(out, 84, selector);
        ExtCodec.putU64(out, 88, value);
        ExtCodec.putU32(out, 96, gas);
        ExtCodec.putU16(out, 100, args.length);
        System.arraycopy(args, 0, out, 102, args.length);
        return out;
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
