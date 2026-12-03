package io.xdag.chain.da;

import io.xdag.chain.ext.ChunkChain;
import io.xdag.chain.ext.ExtKind;
import io.xdag.chain.ext.ChainBlockClassifier;
import io.xdag.chain.ext.Classified;
import io.xdag.core.Block;
import java.util.ArrayList;
import java.util.List;
import org.apache.tuweni.bytes.Bytes32;

/** After FINAL, drop raw chunk bodies. The block hash and {@code BlockInfo} stay. */
public final class ChunkPruner {

    private ChunkPruner() {
    }

    public interface Raw {
        void deleteRaw(Bytes32 hash);
    }

    public static void deleteAll(Raw raw, List<Bytes32> hashes) {
        for (Bytes32 hash : hashes) {
            raw.deleteRaw(hash);
        }
    }

    /** Walk a chunk chain and return every chunk hashlow, including the head. */
    public static List<Bytes32> chain(Bytes32 head, ChunkChain.RawBlockLookup lookup, int maxChunks) {
        List<Bytes32> out = new ArrayList<>();
        Bytes32 cur = head;
        while (cur != null && out.size() < maxChunks) {
            Block block = lookup.get(cur);
            if (block == null) {
                break;
            }
            Classified classified = ChainBlockClassifier.classify(block);
            if (classified.kind() != ExtKind.CHUNK || !classified.isOk()) {
                break;
            }
            out.add(cur);
            cur = classified.as(io.xdag.chain.ext.ChunkExt.class).next();
        }
        return out;
    }
}
