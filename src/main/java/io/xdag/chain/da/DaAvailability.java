package io.xdag.chain.da;

import io.xdag.chain.ext.BatchExt;
import io.xdag.chain.ext.CallExt;
import io.xdag.chain.ext.ChunkChain;
import io.xdag.chain.ext.Classified;
import io.xdag.chain.ext.ExtKind;
import org.apache.tuweni.bytes.Bytes32;

/** A DA input does not execute, and does not get an anchor, until its source symbols are local. */
public final class DaAvailability {

    private DaAvailability() {
    }

    public static boolean executable(Classified classified, ChunkChain.RawBlockLookup lookup, int maxChunks) {
        Bytes32 head = sourceHead(classified);
        if (head == null) {
            return true;
        }
        if (lookup == null) {
            return false;
        }
        return ChunkChain.assemble(head, lookup, maxChunks).isOk();
    }

    private static Bytes32 sourceHead(Classified classified) {
        if (classified == null || !classified.isOk()) {
            return null;
        }
        if (classified.kind() == ExtKind.CALL) {
            CallExt call = classified.as(CallExt.class);
            if ((call.flags() & CallExt.FLAG_DA) == 0) {
                return null;
            }
            return call.argsChainHead();
        }
        if (classified.kind() == ExtKind.BATCH) {
            BatchExt batch = classified.as(BatchExt.class);
            return batch.dataRoot() == null ? null : batch.callsHead();
        }
        return null;
    }
}
