package io.xdag.chain.da;

import io.xdag.chain.ext.ExtCodec;
import io.xdag.crypto.hash.HashUtils;
import java.util.ArrayList;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;

/** Merkle root of 352-byte source symbols. Leaf is {@code sha256(index u32 LE ‖ symbol)}. */
public final class DaMerkle {

    private DaMerkle() {
    }

    public static Bytes32 root(byte[][] symbols) {
        List<Bytes32> level = new ArrayList<>();
        for (int i = 0; i < symbols.length; i++) {
            level.add(leaf(i, symbols[i]));
        }
        if (level.isEmpty()) {
            return HashUtils.sha256(Bytes.EMPTY);
        }
        while (level.size() > 1) {
            if ((level.size() & 1) == 1) {
                level.add(level.get(level.size() - 1));
            }
            List<Bytes32> next = new ArrayList<>();
            for (int i = 0; i < level.size(); i += 2) {
                byte[] cat = new byte[64];
                System.arraycopy(level.get(i).toArray(), 0, cat, 0, 32);
                System.arraycopy(level.get(i + 1).toArray(), 0, cat, 32, 32);
                next.add(HashUtils.sha256(Bytes.wrap(cat)));
            }
            level = next;
        }
        return level.get(0);
    }

    public static List<Bytes32> proof(byte[][] symbols, int index) {
        List<Bytes32> level = new ArrayList<>();
        for (int i = 0; i < symbols.length; i++) {
            level.add(leaf(i, symbols[i]));
        }
        List<Bytes32> siblings = new ArrayList<>();
        int idx = index;
        while (level.size() > 1) {
            if ((level.size() & 1) == 1) {
                level.add(level.get(level.size() - 1));
            }
            int sib = idx ^ 1;
            siblings.add(level.get(sib));
            List<Bytes32> next = new ArrayList<>();
            for (int i = 0; i < level.size(); i += 2) {
                byte[] cat = new byte[64];
                System.arraycopy(level.get(i).toArray(), 0, cat, 0, 32);
                System.arraycopy(level.get(i + 1).toArray(), 0, cat, 32, 32);
                next.add(HashUtils.sha256(Bytes.wrap(cat)));
            }
            level = next;
            idx >>= 1;
        }
        return siblings;
    }

    public static boolean verify(Bytes32 root, int index, byte[] symbol, List<Bytes32> siblings) {
        Bytes32 acc = leaf(index, symbol);
        int idx = index;
        for (Bytes32 sib : siblings) {
            byte[] cat = new byte[64];
            if ((idx & 1) == 1) {
                System.arraycopy(sib.toArray(), 0, cat, 0, 32);
                System.arraycopy(acc.toArray(), 0, cat, 32, 32);
            } else {
                System.arraycopy(acc.toArray(), 0, cat, 0, 32);
                System.arraycopy(sib.toArray(), 0, cat, 32, 32);
            }
            acc = HashUtils.sha256(Bytes.wrap(cat));
            idx >>= 1;
        }
        return acc.equals(root);
    }

    private static Bytes32 leaf(int index, byte[] symbol) {
        byte[] raw = new byte[4 + ReedSolomon.SYMBOL];
        ExtCodec.putU32(raw, 0, index);
        System.arraycopy(symbol, 0, raw, 4, ReedSolomon.SYMBOL);
        return HashUtils.sha256(Bytes.wrap(raw));
    }
}
