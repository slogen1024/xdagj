package io.xdag.chain;

/** SP6 is on only after both the v1 chain activation height and {@code chain.sp6.activation.height}. */
public final class Sp6 {

    private Sp6() {
    }

    public static boolean active(long height, long chainActivation, long sp6Activation) {
        return height >= chainActivation && height >= sp6Activation;
    }
}
