package io.xdag.chain.exec;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.apache.tuweni.bytes.Bytes;

/**
 * Chains with {@code D = 0} or in a braid run serially, in the given order.
 * The rest of a wave may run together. A later wave sees publishes from this one.
 */
public final class ExecSchedule {

    private ExecSchedule() {
    }

    public record Wave(List<Bytes> parallel, List<Bytes> serial) {
    }

    public static Wave wave(List<Bytes> readyInChainOrder, Set<Bytes> zeroDelay, Set<Bytes> braid) {
        List<Bytes> parallel = new ArrayList<>();
        List<Bytes> serial = new ArrayList<>();
        for (Bytes chain : readyInChainOrder) {
            if (zeroDelay.contains(chain) || braid.contains(chain)) {
                serial.add(chain);
            } else {
                parallel.add(chain);
            }
        }
        return new Wave(parallel, serial);
    }
}
