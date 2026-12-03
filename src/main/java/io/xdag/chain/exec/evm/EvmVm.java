package io.xdag.chain.exec.evm;

import io.xdag.crypto.hash.HashUtils;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;

/**
 * Subset of Cancun. Arithmetic, bitwise, KECCAK256, stack, memory, jumps, push/dup/swap,
 * calldata and code copy, storage, CALL family, CREATE/CREATE2, and the block-context opcodes
 * named in the SP6 spec. Any other opcode fails the call.
 */
public final class EvmVm {

    private static final BigInteger MOD = BigInteger.ONE.shiftLeft(256);
    private static final int MAX_STACK = 1024;
    private static final int MAX_DEPTH = 1024;
    private static final byte[] PRECOMPILE = new byte[20];

    static {
        PRECOMPILE[19] = 0x01;
        PRECOMPILE[18] = 0x01;
    }

    private EvmVm() {
    }

    public interface Host {
        byte[] storageGet(byte[] account, byte[] key);

        void storagePut(byte[] account, byte[] key, byte[] value);

        Bytes chainId();

        long number();

        long timestamp();

        long gasPrice();

        Bytes32 blockHash(long n);

        /** Null fails the calling frame. */
        byte[] braidGet(byte[] chainId, byte[] key);

        byte[] codeAt(byte[] account);
    }

    public record Result(boolean ok, long gasUsed, byte[] returnData) {
    }

    public static Result run(byte[] code, byte[] calldata, long value, long gas, byte[] caller, byte[] self, Host host) {
        Frame frame = new Frame(code == null ? new byte[0] : code, calldata == null ? new byte[0] : calldata, value,
                gas, caller, self, 1);
        boolean ok = exec(frame, host, new HashMap<>());
        long used = Math.max(0L, gas - frame.gas);
        return new Result(ok, Math.min(used, gas), ok ? frame.ret : new byte[0]);
    }

    private static boolean exec(Frame f, Host host, Map<Bytes, Long> nonces) {
        Set<Integer> jumps = jumpdests(f.code);
        while (f.pc < f.code.length) {
            int op = f.code[f.pc] & 0xff;
            if (!known(op)) {
                return false;
            }
            int cost = gas(op);
            if (f.gas < cost) {
                return false;
            }
            f.gas -= cost;
            f.pc++;
            try {
                if (!step(f, host, nonces, jumps, op)) {
                    return f.haltOk;
                }
            } catch (RuntimeException e) {
                return false;
            }
        }
        f.haltOk = true;
        return true;
    }

    private static boolean step(Frame f, Host host, Map<Bytes, Long> nonces, Set<Integer> jumps, int op) {
        switch (op) {
            case 0x00 -> {
                f.haltOk = true;
                return false;
            }
            case 0x01 -> f.push(f.pop().add(f.pop()));
            case 0x02 -> f.push(f.pop().multiply(f.pop()));
            case 0x03 -> {
                BigInteger a = f.pop();
                f.push(a.subtract(f.pop()));
            }
            case 0x04 -> div(f, false);
            case 0x05 -> div(f, true);
            case 0x06 -> mod(f, false);
            case 0x07 -> mod(f, true);
            case 0x08 -> {
                BigInteger a = f.pop();
                BigInteger b = f.pop();
                BigInteger n = f.pop();
                f.push(n.signum() == 0 ? BigInteger.ZERO : a.add(b).mod(n));
            }
            case 0x09 -> {
                BigInteger a = f.pop();
                BigInteger b = f.pop();
                BigInteger n = f.pop();
                f.push(n.signum() == 0 ? BigInteger.ZERO : a.multiply(b).mod(n));
            }
            case 0x0a -> {
                BigInteger base = f.pop();
                int exp = f.pop().intValue();
                if (f.gas < 50L * (1 + (Math.max(exp, 0) + 7) / 8)) {
                    return false;
                }
                f.gas -= 50L * (1 + (Math.max(exp, 0) + 7) / 8);
                f.push(base.modPow(BigInteger.valueOf(Math.max(exp, 0)), MOD));
            }
            case 0x0b -> {
                int b = f.pop().intValue();
                BigInteger x = f.pop();
                if (b < 0 || b > 31) {
                    f.push(x);
                } else {
                    int bit = b * 8 + 7;
                    BigInteger signed = x.testBit(bit) ? x.or(MOD.subtract(BigInteger.ONE.shiftLeft(bit + 1)).negate().mod(MOD)) : x.and(BigInteger.ONE.shiftLeft(bit + 1).subtract(BigInteger.ONE));
                    f.push(signed);
                }
            }
            case 0x10 -> f.push(f.pop().compareTo(f.pop()) < 0 ? BigInteger.ONE : BigInteger.ZERO);
            case 0x11 -> f.push(f.pop().compareTo(f.pop()) > 0 ? BigInteger.ONE : BigInteger.ZERO);
            case 0x12 -> cmpSigned(f, true);
            case 0x13 -> cmpSigned(f, false);
            case 0x14 -> f.push(f.pop().equals(f.pop()) ? BigInteger.ONE : BigInteger.ZERO);
            case 0x15 -> f.push(f.pop().signum() == 0 ? BigInteger.ONE : BigInteger.ZERO);
            case 0x16 -> f.push(f.pop().and(f.pop()));
            case 0x17 -> f.push(f.pop().or(f.pop()));
            case 0x18 -> f.push(f.pop().xor(f.pop()));
            case 0x19 -> f.push(MOD.subtract(BigInteger.ONE).xor(f.pop()));
            case 0x1a -> {
                int i = f.pop().intValue();
                BigInteger x = f.pop();
                if (i < 0 || i > 31) {
                    f.push(BigInteger.ZERO);
                } else {
                    f.push(x.shiftRight(8 * (31 - i)).and(BigInteger.valueOf(0xff)));
                }
            }
            case 0x1b -> shift(f, 0);
            case 0x1c -> shift(f, 1);
            case 0x1d -> shift(f, 2);
            case 0x20 -> keccak(f);
            case 0x30 -> f.push(new BigInteger(1, f.self));
            case 0x33 -> f.push(new BigInteger(1, f.caller));
            case 0x34 -> f.push(BigInteger.valueOf(f.value));
            case 0x35 -> {
                int off = f.pop().intValue();
                f.push(wordAt(f.calldata, off));
            }
            case 0x36 -> f.push(BigInteger.valueOf(f.calldata.length));
            case 0x37 -> copyToMem(f, f.calldata);
            case 0x38 -> f.push(BigInteger.valueOf(f.code.length));
            case 0x39 -> copyToMem(f, f.code);
            case 0x3a -> f.push(BigInteger.valueOf(host.gasPrice()));
            case 0x3d -> f.push(BigInteger.valueOf(f.lastRet.length));
            case 0x3e -> copyToMem(f, f.lastRet);
            case 0x40 -> {
                long n = f.pop().longValue();
                Bytes32 h = host.blockHash(n);
                f.push(h == null ? BigInteger.ZERO : new BigInteger(1, h.toArray()));
            }
            case 0x41 -> f.push(new BigInteger(1, host.chainId().toArray()));
            case 0x42 -> f.push(BigInteger.valueOf(host.timestamp()));
            case 0x43 -> f.push(BigInteger.valueOf(host.number()));
            case 0x44 -> f.push(BigInteger.ZERO);
            case 0x46 -> {
                byte[] id = host.chainId().toArray();
                long v = 0L;
                for (int i = 0; i < 8 && i < id.length; i++) {
                    v |= (id[i] & 0xffL) << (8 * i);
                }
                f.push(BigInteger.valueOf(v));
            }
            case 0x48 -> f.push(BigInteger.valueOf(host.gasPrice()));
            case 0x4a -> f.push(BigInteger.ZERO);
            case 0x50 -> f.pop();
            case 0x51 -> {
                int off = f.pop().intValue();
                f.push(wordAt(f.memBytes(off + 32), off));
            }
            case 0x52 -> {
                int off = f.pop().intValue();
                BigInteger val = f.pop();
                f.memBytes(off + 32);
                writeWord(f.mem, off, val);
            }
            case 0x53 -> {
                int off = f.pop().intValue();
                f.memBytes(off + 1);
                f.mem[off] = (byte) f.pop().intValue();
            }
            case 0x54 -> {
                byte[] key = word(f.pop());
                byte[] val = host.storageGet(f.self, key);
                f.push(val == null || val.length == 0 ? BigInteger.ZERO : new BigInteger(1, val));
            }
            case 0x55 -> host.storagePut(f.self, word(f.pop()), word(f.pop()));
            case 0x56 -> {
                int dest = f.pop().intValue();
                if (!jumps.contains(dest)) {
                    return false;
                }
                f.pc = dest;
            }
            case 0x57 -> {
                int dest = f.pop().intValue();
                if (f.pop().signum() != 0) {
                    if (!jumps.contains(dest)) {
                        return false;
                    }
                    f.pc = dest;
                }
            }
            case 0x58 -> f.push(BigInteger.valueOf(f.pc - 1L));
            case 0x59 -> f.push(BigInteger.valueOf(f.mem.length));
            case 0x5a -> f.push(BigInteger.valueOf(Math.max(f.gas, 0)));
            case 0x5b -> {
            }
            case 0x5f -> f.push(BigInteger.ZERO);
            case 0xf0 -> create(f, host, nonces, false);
            case 0xf1 -> call(f, host, nonces, 0);
            case 0xf2 -> call(f, host, nonces, 1);
            case 0xf3 -> {
                f.ret = readMem(f);
                f.haltOk = true;
                return false;
            }
            case 0xf4 -> call(f, host, nonces, 2);
            case 0xf5 -> create(f, host, nonces, true);
            case 0xfa -> call(f, host, nonces, 3);
            case 0xfd -> {
                f.ret = readMem(f);
                f.haltOk = false;
                return false;
            }
            default -> {
                if (op >= 0x60 && op <= 0x7f) {
                    int n = op - 0x5f;
                    if (f.pc + n > f.code.length) {
                        return false;
                    }
                    f.push(new BigInteger(1, Arrays.copyOfRange(f.code, f.pc, f.pc + n)));
                    f.pc += n;
                } else if (op >= 0x80 && op <= 0x8f) {
                    f.dup(op - 0x7f);
                } else if (op >= 0x90 && op <= 0x9f) {
                    f.swap(op - 0x8f);
                } else {
                    return false;
                }
            }
        }
        return true;
    }

    private static void create(Frame f, Host host, Map<Bytes, Long> nonces, boolean create2) {
        long value = f.pop().longValue();
        int inOff = f.pop().intValue();
        int inLen = f.pop().intValue();
        byte[] salt = create2 ? word(f.pop()) : null;
        byte[] init = slice(f.memBytes(inOff + inLen), inOff, inLen);
        Bytes sender = Bytes.wrap(f.self);
        long nonce = nonces.getOrDefault(sender, 0L);
        Bytes addr = create2 ? EvmAddress.create2(host.chainId(), sender, salt, init)
                : EvmAddress.create(host.chainId(), sender, nonce);
        if (!create2) {
            nonces.put(sender, nonce + 1);
        }
        Frame child = new Frame(init, new byte[0], value, f.gas / 64, f.self, addr.toArray(), f.depth + 1);
        f.gas -= child.gas;
        boolean ok = f.depth < MAX_DEPTH && exec(child, host, nonces);
        f.gas += child.gas;
        f.push(ok ? new BigInteger(1, addr.toArray()) : BigInteger.ZERO);
    }

    private static void call(Frame f, Host host, Map<Bytes, Long> nonces, int mode) {
        f.pop(); // gas
        byte[] to = word(f.pop());
        long value = mode == 2 || mode == 3 ? 0L : f.pop().longValue();
        int inOff = f.pop().intValue();
        int inLen = f.pop().intValue();
        int outOff = f.pop().intValue();
        int outLen = f.pop().intValue();
        byte[] args = slice(f.memBytes(Math.max(inOff + inLen, outOff + outLen)), inOff, inLen);
        if (Arrays.equals(Arrays.copyOf(to, 20), PRECOMPILE)) {
            byte[] got = host.braidGet(Arrays.copyOf(args, Math.min(20, args.length)),
                    args.length > 20 ? Arrays.copyOfRange(args, 20, args.length) : new byte[0]);
            if (got == null) {
                f.push(BigInteger.ZERO);
                return;
            }
            f.lastRet = got;
            write(f, outOff, outLen, got);
            f.push(BigInteger.ONE);
            return;
        }
        byte[] code = host.codeAt(Arrays.copyOf(to, 20));
        byte[] caller = mode == 2 ? f.caller : f.self;
        byte[] self = mode == 2 || mode == 1 ? f.self : Arrays.copyOf(to, 20);
        Frame child = new Frame(code == null ? new byte[0] : code, args, value, f.gas / 64, caller, self, f.depth + 1);
        f.gas -= child.gas;
        boolean ok = f.depth < MAX_DEPTH && exec(child, host, nonces);
        f.gas += child.gas;
        f.lastRet = child.ret;
        if (ok) {
            write(f, outOff, outLen, child.ret);
        }
        f.push(ok ? BigInteger.ONE : BigInteger.ZERO);
    }

    private static void keccak(Frame f) {
        int off = f.pop().intValue();
        int len = f.pop().intValue();
        long words = (len + 31L) / 32L;
        if (f.gas < 6 * words) {
            throw new IllegalStateException("gas");
        }
        f.gas -= 6 * words;
        byte[] data = slice(f.memBytes(off + len), off, len);
        f.push(new BigInteger(1, HashUtils.keccak256(org.apache.tuweni.bytes.Bytes.wrap(data)).toArray()));
    }

    private static void div(Frame f, boolean signed) {
        BigInteger a = f.pop();
        BigInteger b = f.pop();
        if (b.signum() == 0) {
            f.push(BigInteger.ZERO);
            return;
        }
        if (!signed) {
            f.push(a.divide(b));
            return;
        }
        f.push(signed(a).divide(signed(b)));
    }

    private static void mod(Frame f, boolean signed) {
        BigInteger a = f.pop();
        BigInteger b = f.pop();
        if (b.signum() == 0) {
            f.push(BigInteger.ZERO);
            return;
        }
        f.push(signed ? signed(a).remainder(signed(b)) : a.remainder(b));
    }

    private static void cmpSigned(Frame f, boolean less) {
        int c = signed(f.pop()).compareTo(signed(f.pop()));
        f.push((less ? c < 0 : c > 0) ? BigInteger.ONE : BigInteger.ZERO);
    }

    private static void shift(Frame f, int dir) {
        int n = f.pop().intValue();
        BigInteger x = f.pop();
        if (n < 0 || n > 255) {
            f.push(BigInteger.ZERO);
            return;
        }
        if (dir == 0) {
            f.push(x.shiftLeft(n));
        } else if (dir == 1) {
            f.push(x.shiftRight(n));
        } else {
            f.push(signed(x).shiftRight(n));
        }
    }

    private static void copyToMem(Frame f, byte[] src) {
        int dest = f.pop().intValue();
        int off = f.pop().intValue();
        int len = f.pop().intValue();
        f.memBytes(dest + len);
        for (int i = 0; i < len; i++) {
            int s = off + i;
            f.mem[dest + i] = s >= 0 && s < src.length ? src[s] : 0;
        }
    }

    private static byte[] readMem(Frame f) {
        int off = f.pop().intValue();
        int len = f.pop().intValue();
        return slice(f.memBytes(off + len), off, len);
    }

    private static void write(Frame f, int off, int len, byte[] data) {
        f.memBytes(off + len);
        int n = Math.min(len, data.length);
        System.arraycopy(data, 0, f.mem, off, n);
    }

    private static BigInteger wordAt(byte[] src, int off) {
        byte[] w = new byte[32];
        for (int i = 0; i < 32; i++) {
            int s = off + i;
            w[i] = s >= 0 && s < src.length ? src[s] : 0;
        }
        return new BigInteger(1, w);
    }

    private static void writeWord(byte[] mem, int off, BigInteger v) {
        byte[] w = word(v);
        System.arraycopy(w, 0, mem, off, 32);
    }

    private static byte[] word(BigInteger v) {
        byte[] raw = mask(v).toByteArray();
        byte[] out = new byte[32];
        int src = Math.max(0, raw.length - 32);
        int len = raw.length - src;
        System.arraycopy(raw, src, out, 32 - len, len);
        return out;
    }

    private static byte[] slice(byte[] src, int off, int len) {
        byte[] out = new byte[Math.max(len, 0)];
        if (off < 0 || len < 0) {
            return out;
        }
        for (int i = 0; i < len && off + i < src.length; i++) {
            if (off + i >= 0) {
                out[i] = src[off + i];
            }
        }
        return out;
    }

    private static BigInteger signed(BigInteger u) {
        BigInteger v = mask(u);
        return v.testBit(255) ? v.subtract(MOD) : v;
    }

    private static BigInteger mask(BigInteger v) {
        BigInteger r = v.mod(MOD);
        return r.signum() < 0 ? r.add(MOD) : r;
    }

    private static Set<Integer> jumpdests(byte[] code) {
        Set<Integer> out = new HashSet<>();
        for (int i = 0; i < code.length; i++) {
            int op = code[i] & 0xff;
            if (op == 0x5b) {
                out.add(i);
            } else if (op >= 0x60 && op <= 0x7f) {
                i += op - 0x5f;
            }
        }
        return out;
    }

    private static boolean known(int op) {
        if (op >= 0x60 && op <= 0x9f) {
            return true;
        }
        return switch (op) {
            case 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0a, 0x0b,
                    0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x1b, 0x1c, 0x1d, 0x20,
                    0x30, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x3d, 0x3e,
                    0x40, 0x41, 0x42, 0x43, 0x44, 0x46, 0x48, 0x4a,
                    0x50, 0x51, 0x52, 0x53, 0x54, 0x55, 0x56, 0x57, 0x58, 0x59, 0x5a, 0x5b, 0x5f,
                    0xf0, 0xf1, 0xf2, 0xf3, 0xf4, 0xf5, 0xfa, 0xfd -> true;
            default -> false;
        };
    }

    /** Static Cancun base costs for the implemented opcodes. Unknown opcodes never reach this. */
    private static int gas(int op) {
        return switch (op) {
            case 0x00, 0x5b -> 0;
            case 0x01, 0x02, 0x03, 0x04, 0x06, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x50, 0x58 -> 3;
            case 0x05, 0x07, 0x0b, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x1b, 0x1c, 0x1d -> 5;
            case 0x08, 0x09 -> 8;
            case 0x0a -> 10;
            case 0x20 -> 30;
            case 0x30, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3a, 0x3d, 0x3e, 0x41, 0x42, 0x43, 0x44,
                    0x46, 0x48, 0x4a, 0x59, 0x5a -> 2;
            case 0x40 -> 2600;
            case 0x51, 0x52, 0x53 -> 3;
            case 0x54 -> 2100;
            case 0x55 -> 5000;
            case 0x56, 0x57 -> 8;
            case 0xf3, 0xfd -> 0;
            case 0xf0, 0xf5 -> 32000;
            case 0xf1, 0xf2, 0xf4, 0xfa -> 2600;
            default -> op >= 0x60 && op <= 0x7f ? 3 : 3;
        };
    }

    private static final class Frame {
        final byte[] code;
        final byte[] calldata;
        final long value;
        final byte[] caller;
        final byte[] self;
        final int depth;
        long gas;
        int pc;
        byte[] mem = new byte[0];
        byte[] ret = new byte[0];
        byte[] lastRet = new byte[0];
        boolean haltOk;
        final ArrayDeque<BigInteger> stack = new ArrayDeque<>();

        Frame(byte[] code, byte[] calldata, long value, long gas, byte[] caller, byte[] self, int depth) {
            this.code = code;
            this.calldata = calldata;
            this.value = value;
            this.gas = gas;
            this.caller = caller == null ? new byte[20] : Arrays.copyOf(caller, 20);
            this.self = self == null ? new byte[20] : Arrays.copyOf(self, 20);
            this.depth = depth;
        }

        void push(BigInteger v) {
            if (stack.size() >= MAX_STACK) {
                throw new IllegalStateException("stack");
            }
            stack.push(mask(v));
        }

        BigInteger pop() {
            if (stack.isEmpty()) {
                throw new IllegalStateException("stack");
            }
            return stack.pop();
        }

        void dup(int n) {
            BigInteger[] tmp = stack.toArray(BigInteger[]::new);
            if (n < 1 || n > tmp.length) {
                throw new IllegalStateException("dup");
            }
            push(tmp[n - 1]);
        }

        void swap(int n) {
            BigInteger[] tmp = stack.toArray(BigInteger[]::new);
            if (n < 1 || n >= tmp.length) {
                throw new IllegalStateException("swap");
            }
            BigInteger a = tmp[0];
            tmp[0] = tmp[n];
            tmp[n] = a;
            stack.clear();
            for (int i = tmp.length - 1; i >= 0; i--) {
                stack.push(tmp[i]);
            }
        }

        byte[] memBytes(int need) {
            if (need < 0) {
                throw new IllegalStateException("mem");
            }
            if (need > mem.length) {
                int size = Math.max(need, mem.length * 2);
                mem = Arrays.copyOf(mem, size);
            }
            return mem;
        }
    }
}
