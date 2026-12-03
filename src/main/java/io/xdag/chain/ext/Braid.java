package io.xdag.chain.ext;

import io.xdag.crypto.hash.HashUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;

/** ANCHOR flags.bit0 braid body. Records are 92 bytes. {@code anchorHash} is the previous anchor. */
public final class Braid {

    public static final int RECORD = 92;
    public static final int MIN = 2;
    public static final int MAX = 64;

    private Braid() {
    }

    public record Peer(Bytes chainId, long seq, Bytes32 anchorHash, Bytes32 stateRoot) {
        public Peer {
            chainId = Bytes.wrap(chainId.toArray());
            anchorHash = Bytes32.wrap(anchorHash.toArray());
            stateRoot = Bytes32.wrap(stateRoot.toArray());
        }

        public byte[] encode() {
            byte[] a = new byte[RECORD];
            System.arraycopy(chainId.toArray(), 0, a, 0, 20);
            ExtCodec.putU64(a, 20, seq);
            System.arraycopy(anchorHash.toArray(), 0, a, 28, 32);
            System.arraycopy(stateRoot.toArray(), 0, a, 60, 32);
            return a;
        }
    }

    public static ExtResult<List<Peer>> parse(byte[] raw) {
        if (raw == null || raw.length % RECORD != 0) {
            return ExtResult.fail(ExtError.BAD_LENGTH);
        }
        int n = raw.length / RECORD;
        if (n < MIN || n > MAX) {
            return ExtResult.fail(ExtError.BAD_LENGTH);
        }
        List<Peer> peers = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int o = i * RECORD;
            peers.add(new Peer(Bytes.wrap(Arrays.copyOfRange(raw, o, o + 20)), ExtCodec.u64(raw, o + 20),
                    Bytes32.wrap(Arrays.copyOfRange(raw, o + 28, o + 60)),
                    Bytes32.wrap(Arrays.copyOfRange(raw, o + 60, o + 92))));
        }
        return ExtResult.ok(peers);
    }

    public static Bytes32 root(List<Peer> peers) {
        List<Peer> sorted = new ArrayList<>(peers);
        sorted.sort(Comparator.comparing(Peer::chainId, Braid::compare));
        byte[] raw = new byte[sorted.size() * RECORD];
        for (int i = 0; i < sorted.size(); i++) {
            System.arraycopy(sorted.get(i).encode(), 0, raw, i * RECORD, RECORD);
        }
        return HashUtils.sha256(org.apache.tuweni.bytes.Bytes.wrap(raw));
    }

    /** The self record must name the previous anchor and the pre-state, never this block's hash. */
    public static boolean self(AnchorExt anchor, Bytes32 preState, Bytes32 thisBlockHash, Peer self) {
        if (self == null || anchor.braidRoot() == null) {
            return false;
        }
        if (self.anchorHash().equals(thisBlockHash)) {
            return false;
        }
        return self.chainId().equals(anchor.chainId())
                && self.seq() == anchor.seq()
                && self.anchorHash().equals(anchor.prevAnchor())
                && self.stateRoot().equals(preState);
    }

    /**
     * {@code anchors} is keyed by chain id and returns that chain's anchor at this step.
     * A missing anchor is not closed and is not a rejection: {@code missing} is set.
     * A present anchor with a different root or main block is a rejection.
     */
    public static Closure close(List<Peer> peers, java.util.function.Function<Bytes, AnchorExt> anchors) {
        if (peers.size() < MIN) {
            return new Closure(false, false);
        }
        Bytes32 root = root(peers);
        Bytes32 main = null;
        boolean missing = false;
        for (Peer peer : peers) {
            AnchorExt anchor = anchors.apply(peer.chainId());
            if (anchor == null) {
                missing = true;
                continue;
            }
            if (anchor.braidRoot() == null || !anchor.braidRoot().equals(root)
                    || !anchor.prevAnchor().equals(peer.anchorHash()) || peer.seq() != anchor.seq()) {
                return new Closure(false, false);
            }
            if (main == null) {
                main = anchor.mainBlock();
            } else if (!main.equals(anchor.mainBlock())) {
                return new Closure(false, false);
            }
        }
        return new Closure(!missing, missing);
    }

    public record Closure(boolean closed, boolean missing) {
    }

    /** Non-final members rewind to {@code seq - 1}. Already-final members stay. */
    public static List<Peer> rewind(List<Peer> peers, java.util.function.Predicate<Bytes> fin, Bytes voided) {
        List<Peer> out = new ArrayList<>();
        for (Peer peer : peers) {
            if (fin.test(peer.chainId())) {
                continue;
            }
            out.add(peer);
        }
        if (out.stream().noneMatch(p -> p.chainId().equals(voided)) && peers.stream().anyMatch(p -> p.chainId().equals(voided))) {
            // voided chain was final; nothing else to add
        }
        return out;
    }

    /**
     * Read a member's pre-step value. {@code null} means this node does not have that member's
     * pre-state, which must stop the step. A missing key is a successful empty read.
     */
    public static byte[] preState(java.util.Map<Bytes, java.util.Map<Bytes, byte[]>> pre, Bytes chain, Bytes key) {
        java.util.Map<Bytes, byte[]> rows = pre.get(chain);
        if (rows == null) {
            return null;
        }
        byte[] value = rows.get(key);
        return value == null ? new byte[0] : value.clone();
    }

    public static int compare(Bytes a, Bytes b) {
        byte[] x = a.toArray();
        byte[] y = b.toArray();
        int n = Math.min(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int c = (x[i] & 0xff) - (y[i] & 0xff);
            if (c != 0) {
                return c;
            }
        }
        return x.length - y.length;
    }
}
