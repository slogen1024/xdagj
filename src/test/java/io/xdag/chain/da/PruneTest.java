package io.xdag.chain.da;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import io.xdag.chain.ext.ChunkChain;
import io.xdag.chain.ext.ExtError;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class PruneTest {

    @Test
    public void keepsHashDropsBody() {
        Bytes32 hash = Bytes32.repeat((byte) 4);
        Map<Bytes32, byte[]> raw = new HashMap<>();
        Map<Bytes32, byte[]> info = new HashMap<>();
        raw.put(hash, new byte[512]);
        info.put(hash, hash.toArray());
        assertNotNull(raw.get(hash));
        ChunkPruner.deleteAll(raw::remove, List.of(hash));
        assertNull(raw.get(hash));
        assertEquals(hash, Bytes32.wrap(info.get(hash)));
        ChunkChain.RawBlockLookup lookup = new ChunkChain.RawBlockLookup() {
            @Override
            public io.xdag.core.Block get(Bytes32 hashLow) {
                return null;
            }

            @Override
            public boolean pruned(Bytes32 hashLow) {
                return info.containsKey(hashLow) && !raw.containsKey(hashLow);
            }
        };
        assertEquals(ExtError.CHUNK_PRUNED, ChunkChain.assemble(hash, lookup, 4).error());
    }
}
