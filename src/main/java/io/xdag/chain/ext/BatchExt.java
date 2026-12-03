package io.xdag.chain.ext;

import io.xdag.core.Address;
import java.util.Arrays;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;

/**
 * BATCH (kind 8). One paying block links a chunk chain of compact signed calls.
 * flags.bit0 carries a data root and a second link to the parity chain.
 */
public record BatchExt(int flags, Bytes chainId, int count, Bytes32 callsHead, Bytes32 dataRoot, Bytes32 parityHead) {

    public static final int FLAG_DA = 0x01;

    public BatchExt {
        if (flags != 0 && flags != FLAG_DA) {
            throw new IllegalArgumentException("flags: " + flags);
        }
        if (chainId == null || chainId.size() != 20) {
            throw new IllegalArgumentException("chainId");
        }
        if (count <= 0 || count > 0xFFFF) {
            throw new IllegalArgumentException("count: " + count);
        }
        if (callsHead == null) {
            throw new IllegalArgumentException("callsHead");
        }
        boolean da = flags == FLAG_DA;
        if (da != (dataRoot != null) || da != (parityHead != null)) {
            throw new IllegalArgumentException("DA fields");
        }
        chainId = Bytes.wrap(chainId.toArray());
        callsHead = Bytes32.wrap(callsHead.toArray());
        dataRoot = dataRoot == null ? null : Bytes32.wrap(dataRoot.toArray());
        parityHead = parityHead == null ? null : Bytes32.wrap(parityHead.toArray());
    }

    public static ExtResult<BatchExt> decode(Bytes32 header, List<Bytes32> payload, List<Address> links) {
        if (header == null) {
            return ExtResult.fail(ExtError.NO_EXT);
        }
        if (payload == null) {
            return ExtResult.fail(ExtError.PAYLOAD_COUNT_MISMATCH);
        }
        if (links == null) {
            links = List.of();
        }
        for (Address link : links) {
            if (link == null) {
                return ExtResult.fail(ExtError.MISSING_LINK);
            }
        }
        byte[] h = header.toArray();
        if (ExtCodec.u8(h, 0) != ExtKind.BATCH.code()) {
            return ExtResult.fail(ExtError.UNKNOWN_KIND);
        }
        int flags = ExtCodec.u8(h, 1);
        if ((flags & ~FLAG_DA) != 0 || !ExtCodec.isZero(h, 24, 32)) {
            return ExtResult.fail(ExtError.RESERVED_NONZERO);
        }
        int count = ExtCodec.u16(h, 22);
        if (count == 0) {
            return ExtResult.fail(ExtError.BAD_LENGTH);
        }
        boolean da = flags == FLAG_DA;
        if (da) {
            if (payload.size() != 1 || payload.get(0) == null) {
                return ExtResult.fail(ExtError.PAYLOAD_COUNT_MISMATCH);
            }
            if (links.size() != 2) {
                return links.size() < 2 ? ExtResult.fail(ExtError.MISSING_LINK) : ExtResult.fail(ExtError.EXTRA_LINK);
            }
            return ExtResult.ok(new BatchExt(flags, Bytes.wrap(Arrays.copyOfRange(h, 2, 22)), count,
                    Bytes32.wrap(links.get(0).getAddress().toArray()), payload.get(0),
                    Bytes32.wrap(links.get(1).getAddress().toArray())));
        }
        if (!payload.isEmpty()) {
            return ExtResult.fail(ExtError.PAYLOAD_COUNT_MISMATCH);
        }
        if (links.size() != 1) {
            return links.isEmpty() ? ExtResult.fail(ExtError.MISSING_LINK) : ExtResult.fail(ExtError.EXTRA_LINK);
        }
        return ExtResult.ok(new BatchExt(flags, Bytes.wrap(Arrays.copyOfRange(h, 2, 22)), count,
                Bytes32.wrap(links.get(0).getAddress().toArray()), null, null));
    }

    public Bytes32 encodeHeader() {
        byte[] h = new byte[32];
        h[0] = ExtKind.BATCH.code();
        h[1] = (byte) flags;
        System.arraycopy(chainId.toArray(), 0, h, 2, 20);
        ExtCodec.putU16(h, 22, count);
        return Bytes32.wrap(h);
    }

    public List<Bytes32> encodePayload() {
        return dataRoot == null ? List.of() : List.of(dataRoot);
    }
}
