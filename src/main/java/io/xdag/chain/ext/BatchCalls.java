package io.xdag.chain.ext;

import io.xdag.crypto.core.CryptoProvider;
import io.xdag.crypto.hash.HashUtils;
import io.xdag.crypto.keys.ECKeyPair;
import io.xdag.crypto.keys.PublicKey;
import io.xdag.crypto.keys.Signature;
import io.xdag.crypto.keys.Signer;
import java.math.BigInteger;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.params.ParametersWithRandom;
import org.bouncycastle.crypto.signers.ECDSASigner;

/** Compact signed calls packed into a BATCH chunk chain. An empty-args record is 102 bytes. */
public final class BatchCalls {

    public static final int HEADER = 102;
    public static final byte[] DOMAIN = "xdag-batch-v1".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private static final BigInteger N = new BigInteger(
            "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16);
    private static final BigInteger HALF_N = N.shiftRight(1);
    private static final SecureRandom RNG = new SecureRandom();

    private BatchCalls() {
    }

    public record Call(byte[] sig, Bytes contract, int selector, long value, long gasLimit, byte[] args,
            Bytes sender, String error) {

        public boolean ok() {
            return error == null;
        }
    }

    public static byte[] preimage(Bytes chainId, Bytes contract, int selector, long value, long gasLimit, byte[] args) {
        byte[] body = args == null ? new byte[0] : args;
        byte[] out = new byte[DOMAIN.length + 20 + 20 + 4 + 8 + 4 + 2 + body.length];
        int o = 0;
        System.arraycopy(DOMAIN, 0, out, o, DOMAIN.length);
        o += DOMAIN.length;
        System.arraycopy(chainId.toArray(), 0, out, o, 20);
        o += 20;
        System.arraycopy(contract.toArray(), 0, out, o, 20);
        o += 20;
        ExtCodec.putU32(out, o, selector & 0xffffffffL);
        o += 4;
        ExtCodec.putU64(out, o, value);
        o += 8;
        ExtCodec.putU32(out, o, gasLimit);
        o += 4;
        ExtCodec.putU16(out, o, body.length);
        o += 2;
        System.arraycopy(body, 0, out, o, body.length);
        return out;
    }

    public static byte[] sign(ECKeyPair key, Bytes chainId, Bytes contract, int selector, long value, long gasLimit,
            byte[] args) {
        Bytes32 hash = HashUtils.sha256(Bytes.wrap(preimage(chainId, contract, selector, value, gasLimit, args)));
        Bytes sender = key.toAddress();
        // Both y-parities recover a key that verifies. The record has no recid, and the first
        // successful recovery (recid 0) wins, so the published signature has to be recid 0.
        Signature det = Signer.sign(hash, key);
        if (recid0(hash, det.getR(), det.getS(), sender)) {
            return rs(det.getR(), det.getS());
        }
        ECPrivateKeyParameters priv = new ECPrivateKeyParameters(key.getPrivateKey().toBigInteger(),
                CryptoProvider.getCurve());
        for (int i = 0; i < 64; i++) {
            ECDSASigner signer = new ECDSASigner();
            signer.init(true, new ParametersWithRandom(priv, RNG));
            BigInteger[] pair = signer.generateSignature(hash.toArrayUnsafe());
            BigInteger s = pair[1].compareTo(HALF_N) > 0 ? N.subtract(pair[1]) : pair[1];
            if (recid0(hash, pair[0], s, sender)) {
                return rs(pair[0], s);
            }
        }
        throw new IllegalStateException("no recid-0 batch signature");
    }

    private static boolean recid0(Bytes32 hash, BigInteger r, BigInteger s, Bytes sender) {
        try {
            Signature sig = Signature.create(r, s, (byte) 0);
            PublicKey pub = Signer.recoverPublicKey(hash, sig);
            return sender.equals(ECKeyPair.fromPublicKey(pub).toAddress());
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static byte[] rs(BigInteger r, BigInteger s) {
        byte[] out = new byte[64];
        put32(out, 0, r);
        put32(out, 32, s);
        return out;
    }

    private static void put32(byte[] dest, int off, BigInteger v) {
        byte[] raw = v.toByteArray();
        int src = Math.max(0, raw.length - 32);
        int len = Math.min(32, raw.length - src);
        System.arraycopy(raw, src, dest, off + 32 - len, len);
    }

    public static List<Call> parse(byte[] raw, Bytes chainId, int count, long maxCallGas) {
        List<Call> out = new ArrayList<>();
        int o = 0;
        for (int i = 0; i < count; i++) {
            if (raw.length - o < HEADER) {
                return List.of();
            }
            int argsLen = ExtCodec.u16(raw, o + 100);
            if (raw.length - o < HEADER + argsLen) {
                return List.of();
            }
            byte[] sig = Arrays.copyOfRange(raw, o, o + 64);
            Bytes contract = Bytes.wrap(Arrays.copyOfRange(raw, o + 64, o + 84));
            int selector = (int) ExtCodec.u32(raw, o + 84);
            long value = ExtCodec.u64(raw, o + 88);
            long gasLimit = ExtCodec.u32(raw, o + 96);
            byte[] args = Arrays.copyOfRange(raw, o + HEADER, o + HEADER + argsLen);
            o += HEADER + argsLen;
            out.add(recover(chainId, sig, contract, selector, value, gasLimit, args, maxCallGas));
        }
        if (o != raw.length) {
            return List.of();
        }
        return out;
    }

    public static Call recover(Bytes chainId, byte[] sig, Bytes contract, int selector, long value, long gasLimit,
            byte[] args, long maxCallGas) {
        if (sig.length != 64 || !lowS(sig)) {
            return new Call(sig, contract, selector, value, gasLimit, args, null, "sig");
        }
        if (gasLimit < 1 || gasLimit > maxCallGas) {
            return new Call(sig, contract, selector, value, gasLimit, args, null, "gas");
        }
        Bytes32 hash = HashUtils.sha256(Bytes.wrap(preimage(chainId, contract, selector, value, gasLimit, args)));
        for (int recid = 0; recid <= 1; recid++) {
            byte[] enc = Arrays.copyOf(sig, 65);
            enc[64] = (byte) recid;
            try {
                Signature decoded = Signature.decode(Bytes.wrap(enc));
                PublicKey key = Signer.recoverPublicKey(hash, decoded);
                if (!Signer.verify(hash, decoded, key)) {
                    continue;
                }
                Bytes sender = ECKeyPair.fromPublicKey(key).toAddress();
                return new Call(sig, contract, selector, value, gasLimit, args, sender, null);
            } catch (Exception ignored) {
                // try the other recovery id
            }
        }
        return new Call(sig, contract, selector, value, gasLimit, args, null, "recover");
    }

    public static boolean lowS(byte[] sig) {
        BigInteger s = new BigInteger(1, Arrays.copyOfRange(sig, 32, 64));
        return s.signum() > 0 && s.compareTo(HALF_N) <= 0 && new BigInteger(1, Arrays.copyOf(sig, 32)).signum() > 0;
    }

    public static Bytes32 spentKey(byte[] sig) {
        byte[] tag = "xdag-batch-spent-v1".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        byte[] buf = new byte[tag.length + sig.length];
        System.arraycopy(tag, 0, buf, 0, tag.length);
        System.arraycopy(sig, 0, buf, tag.length, sig.length);
        return HashUtils.sha256(Bytes.wrap(buf));
    }
}
