package io.xdag.chain.da;

/** Systematic Reed-Solomon over GF(2^8), polynomial 0x11D, points 0..n-1, n = 2k, k &lt;= 128. */
public final class ReedSolomon {

    public static final int SYMBOL = 352;
    public static final int STRIPE = 128;
    private static final int POLY = 0x11d;
    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) {
                x ^= POLY;
            }
        }
        for (int i = 255; i < 512; i++) {
            EXP[i] = EXP[i - 255];
        }
    }

    private ReedSolomon() {
    }

    public static int stripes(int k) {
        return (k + STRIPE - 1) / STRIPE;
    }

    /** Parity symbols, stripe by stripe, each 352 bytes. */
    public static byte[][] parity(byte[][] source) {
        int k = source.length;
        java.util.List<byte[]> out = new java.util.ArrayList<>();
        for (int s = 0; s < stripes(k); s++) {
            int from = s * STRIPE;
            int ks = Math.min(STRIPE, k - from);
            byte[][] stripe = new byte[ks][];
            System.arraycopy(source, from, stripe, 0, ks);
            byte[][] par = stripeParity(stripe);
            java.util.Collections.addAll(out, par);
        }
        return out.toArray(byte[][]::new);
    }

    /** Recover source symbols of one stripe from any {@code k} evaluations. {@code at[i]} is the x coordinate. */
    public static byte[][] recover(byte[][] symbols, int[] at, int k) {
        if (symbols.length < k) {
            return null;
        }
        byte[][] out = new byte[k][SYMBOL];
        for (int col = 0; col < SYMBOL; col++) {
            int[] y = new int[k];
            int[] xs = new int[k];
            for (int i = 0; i < k; i++) {
                xs[i] = at[i];
                y[i] = symbols[i][col] & 0xff;
            }
            for (int x = 0; x < k; x++) {
                out[x][col] = (byte) eval(xs, y, x);
            }
        }
        return out;
    }

    private static byte[][] stripeParity(byte[][] source) {
        int k = source.length;
        byte[][] parity = new byte[k][SYMBOL];
        for (int col = 0; col < SYMBOL; col++) {
            int[] xs = new int[k];
            int[] y = new int[k];
            for (int i = 0; i < k; i++) {
                xs[i] = i;
                y[i] = source[i][col] & 0xff;
            }
            for (int p = 0; p < k; p++) {
                parity[p][col] = (byte) eval(xs, y, k + p);
            }
        }
        return parity;
    }

    private static int eval(int[] xs, int[] ys, int x) {
        int acc = 0;
        for (int i = 0; i < xs.length; i++) {
            int num = 1;
            int den = 1;
            for (int j = 0; j < xs.length; j++) {
                if (i == j) {
                    continue;
                }
                num = mul(num, x ^ xs[j]);
                den = mul(den, xs[i] ^ xs[j]);
            }
            acc ^= mul(ys[i], mul(num, inv(den)));
        }
        return acc;
    }

    private static int mul(int a, int b) {
        if (a == 0 || b == 0) {
            return 0;
        }
        return EXP[LOG[a] + LOG[b]];
    }

    private static int inv(int a) {
        if (a == 0) {
            throw new IllegalArgumentException("inverse of 0");
        }
        return EXP[255 - LOG[a]];
    }
}
