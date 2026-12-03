package io.xdag.chain.exec.evm;

import io.xdag.chain.ext.ExtCodec;
import io.xdag.crypto.hash.HashUtils;
import java.nio.charset.StandardCharsets;
import org.apache.tuweni.bytes.Bytes;

/** Chain and contract addresses stay on sha256. keccak is only the EVM KECCAK256 opcode. */
public final class EvmAddress {

    private static final byte[] CREATE = "xdag-evm-create".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CREATE2 = "xdag-evm-create2".getBytes(StandardCharsets.US_ASCII);

    private EvmAddress() {
    }

    public static Bytes create(Bytes chainId, Bytes sender, long nonce) {
        byte[] raw = new byte[CREATE.length + 20 + 20 + 8];
        int o = copy(raw, 0, CREATE);
        o = copy(raw, o, chainId.toArray());
        o = copy(raw, o, sender.toArray());
        ExtCodec.putU64(raw, o, nonce);
        return HashUtils.sha256(Bytes.wrap(raw)).slice(0, 20);
    }

    public static Bytes create2(Bytes chainId, Bytes sender, byte[] salt, byte[] initcode) {
        byte[] initHash = HashUtils.sha256(Bytes.wrap(initcode)).toArray();
        byte[] raw = new byte[CREATE2.length + 20 + 20 + 32 + 32];
        int o = copy(raw, 0, CREATE2);
        o = copy(raw, o, chainId.toArray());
        o = copy(raw, o, sender.toArray());
        o = copy(raw, o, salt);
        copy(raw, o, initHash);
        return HashUtils.sha256(Bytes.wrap(raw)).slice(0, 20);
    }

    private static int copy(byte[] dst, int off, byte[] src) {
        System.arraycopy(src, 0, dst, off, src.length);
        return off + src.length;
    }
}
