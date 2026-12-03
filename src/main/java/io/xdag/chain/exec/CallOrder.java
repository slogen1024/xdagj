package io.xdag.chain.exec;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.apache.tuweni.bytes.Bytes32;

/** {@code order = 1} sorts CALL and BATCH by block hash. DEPLOY and other kinds stay in front. */
public final class CallOrder {

    private CallOrder() {
    }

    public static List<ChainInput> apply(int order, List<ChainInput> segment) {
        if (order != 1 || segment.size() < 2) {
            return segment;
        }
        List<ChainInput> front = new ArrayList<>();
        List<Indexed> calls = new ArrayList<>();
        for (int i = 0; i < segment.size(); i++) {
            ChainInput in = segment.get(i);
            if (in.kind() == ChainInput.Kind.CALL || in.kind() == ChainInput.Kind.BATCH) {
                calls.add(new Indexed(i, in));
            } else {
                front.add(in);
            }
        }
        calls.sort(Comparator.comparing((Indexed i) -> i.in.inputHash(), CallOrder::hash).thenComparingInt(i -> i.index));
        List<ChainInput> out = new ArrayList<>(segment.size());
        out.addAll(front);
        for (Indexed i : calls) {
            out.add(i.in);
        }
        return out;
    }

    public static int hash(Bytes32 a, Bytes32 b) {
        byte[] x = a.toArray();
        byte[] y = b.toArray();
        for (int i = 0; i < x.length; i++) {
            int c = (x[i] & 0xff) - (y[i] & 0xff);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private record Indexed(int index, ChainInput in) {
    }
}
