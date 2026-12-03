package io.xdag.chain.da;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.apache.tuweni.bytes.Bytes32;
import io.xdag.chain.p2p.ChainCodec;

/** {@code 0x20} request is 52 bytes. {@code 0x21} reply rejects trailing bytes. */
public final class DaSample {

    public static final int REQUEST = 52;
    public static final int OK = 0;
    public static final int ABSENT = 1;
    public static final int PRUNED = 2;

    private DaSample() {
    }

    public record Request(long requestId, Bytes32 chunkHead, int symbolIndex, long nonce) {
    }

    public record Reply(long requestId, int status, Bytes32 chunkHead, int symbolIndex, byte[] symbol,
            List<Bytes32> proof) {
    }

    public static byte[] encodeRequest(Request req) {
        ByteBuffer buf = ByteBuffer.allocate(REQUEST);
        buf.putLong(req.requestId());
        buf.put(req.chunkHead().toArray());
        buf.putInt(req.symbolIndex());
        buf.putLong(req.nonce());
        return buf.array();
    }

    public static Request decodeRequest(byte[] body) {
        if (body.length != REQUEST) {
            throw ChainCodec.malformed("da request");
        }
        ByteBuffer buf = ByteBuffer.wrap(body);
        long id = buf.getLong();
        byte[] head = new byte[32];
        buf.get(head);
        int index = buf.getInt();
        long nonce = buf.getLong();
        return new Request(id, Bytes32.wrap(head), index, nonce);
    }

    public static byte[] encodeReply(Reply reply) {
        int proofBytes = reply.status() == OK ? 32 + 4 + ReedSolomon.SYMBOL + 1 + reply.proof().size() * 32 : 0;
        ByteBuffer buf = ByteBuffer.allocate(8 + 1 + proofBytes);
        buf.putLong(reply.requestId());
        buf.put((byte) reply.status());
        if (reply.status() == OK) {
            buf.put(reply.chunkHead().toArray());
            buf.putInt(reply.symbolIndex());
            buf.put(reply.symbol());
            buf.put((byte) reply.proof().size());
            for (Bytes32 sib : reply.proof()) {
                buf.put(sib.toArray());
            }
        }
        return buf.array();
    }

    public static Reply decodeReply(byte[] body) {
        if (body.length < 9) {
            throw ChainCodec.malformed("da reply");
        }
        ByteBuffer buf = ByteBuffer.wrap(body);
        long id = buf.getLong();
        int status = buf.get() & 0xff;
        if (status != OK) {
            if (buf.hasRemaining()) {
                throw ChainCodec.malformed("da reply trailing");
            }
            return new Reply(id, status, null, 0, null, List.of());
        }
        if (buf.remaining() < 32 + 4 + ReedSolomon.SYMBOL + 1) {
            throw ChainCodec.malformed("da reply truncated");
        }
        byte[] head = new byte[32];
        buf.get(head);
        int index = buf.getInt();
        byte[] symbol = new byte[ReedSolomon.SYMBOL];
        buf.get(symbol);
        int n = buf.get() & 0xff;
        if (buf.remaining() != n * 32) {
            throw ChainCodec.malformed("da reply trailing");
        }
        List<Bytes32> proof = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            byte[] sib = new byte[32];
            buf.get(sib);
            proof.add(Bytes32.wrap(sib));
        }
        return new Reply(id, status, Bytes32.wrap(head), index, symbol, proof);
    }
}
