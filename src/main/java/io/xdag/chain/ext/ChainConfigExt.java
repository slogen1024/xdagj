/*
 * The MIT License (MIT)
 *
 * Copyright (c) 2020-2030 The XdagJ Developers
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package io.xdag.chain.ext;

import org.apache.tuweni.bytes.Bytes32;

/**
 * Chain configuration carried by a new-chain DEPLOY (the second payload field, present only when
 * {@link DeployExt#FLAG_NEW_CHAIN} is set). Layout: b0..7 {@code gasPriceNano} u64 | b8..11
 * {@code deliveryDelayD} u32 | b12..15 {@code maxCallGas} u32 | b16..31 zero.
 *
 * <p>{@code gasPriceNano} is the raw little-endian 64-bit bit pattern of the gas price in nano-XDAG
 * per gas unit; it is unconstrained by this record (any of the 2^64 bit patterns round-trips). Values
 * at or above 2^63 come back as a negative {@code long} — compare two {@code gasPriceNano} values with
 * {@link Long#compareUnsigned(long, long)}, never with {@code <}/{@code >}. {@code deliveryDelayD} and
 * {@code maxCallGas} are true u32 quantities and are range-checked accordingly.
 *
 * <p>The compact constructor only enforces that the record can round-trip through the wire format:
 * {@code deliveryDelayD} and {@code maxCallGas} must fit a u32 ({@code gasPriceNano} is unconstrained,
 * being a raw u64 bit pattern).
 *
 * <p>{@link #decode} validates the reserved zero tail (bytes 16..31); it never throws.
 *
 * <p>{@link #encode()} throws {@link IllegalArgumentException} if {@code deliveryDelayD} or
 * {@code maxCallGas} do not fit their header width; the compact constructor already rejects such
 * values, so this cannot happen for an instance built through the public constructor.
 */
public record ChainConfigExt(long gasPriceNano, long deliveryDelayD, long maxCallGas, int vm, int order) {

    public static final int VM_WASM = 0;
    public static final int VM_EVM = 1;
    public static final int ORDER_DFS = 0;
    public static final int ORDER_HASH = 1;

    /** v1 constructor: wasm and DFS. The tail of {@link #encode()} stays zero. */
    public ChainConfigExt(long gasPriceNano, long deliveryDelayD, long maxCallGas) {
        this(gasPriceNano, deliveryDelayD, maxCallGas, VM_WASM, ORDER_DFS);
    }

    public ChainConfigExt {
        if (deliveryDelayD < 0 || deliveryDelayD > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("deliveryDelayD out of u32 range: " + deliveryDelayD);
        }
        if (maxCallGas < 0 || maxCallGas > 0xFFFFFFFFL) {
            throw new IllegalArgumentException("maxCallGas out of u32 range: " + maxCallGas);
        }
        if (vm != VM_WASM && vm != VM_EVM) {
            throw new IllegalArgumentException("vm: " + vm);
        }
        if (order != ORDER_DFS && order != ORDER_HASH) {
            throw new IllegalArgumentException("order: " + order);
        }
    }

    /** v1 decode: bytes 16..31 must be zero. */
    public static ExtResult<ChainConfigExt> decode(Bytes32 field) {
        return decode(field, false);
    }

    /**
     * @param sp6 when true, byte 16 is {@code vm} (0 wasm, 1 evm) and byte 17 is {@code order}
     *            (0 DFS, 1 hash). Bytes 18..31 must still be zero. When false, bytes 16..31 must be zero.
     */
    public static ExtResult<ChainConfigExt> decode(Bytes32 field, boolean sp6) {
        if (field == null) {
            return ExtResult.fail(ExtError.PAYLOAD_COUNT_MISMATCH);
        }
        byte[] a = field.toArray();
        if (!sp6) {
            if (!ExtCodec.isZero(a, 16, 32)) {
                return ExtResult.fail(ExtError.RESERVED_NONZERO);
            }
            return ExtResult.ok(new ChainConfigExt(ExtCodec.u64(a, 0), ExtCodec.u32(a, 8), ExtCodec.u32(a, 12)));
        }
        if (!ExtCodec.isZero(a, 18, 32)) {
            return ExtResult.fail(ExtError.RESERVED_NONZERO);
        }
        int vm = a[16] & 0xff;
        int order = a[17] & 0xff;
        if ((vm != VM_WASM && vm != VM_EVM) || (order != ORDER_DFS && order != ORDER_HASH)) {
            return ExtResult.fail(ExtError.RESERVED_NONZERO);
        }
        return ExtResult.ok(new ChainConfigExt(ExtCodec.u64(a, 0), ExtCodec.u32(a, 8), ExtCodec.u32(a, 12), vm, order));
    }

    /** Encodes the 32-byte chain config field. {@code vm} and {@code order} of 0 leave the tail zero. */
    public Bytes32 encode() {
        byte[] a = new byte[32];
        ExtCodec.putU64(a, 0, gasPriceNano);
        ExtCodec.putU32(a, 8, deliveryDelayD);
        ExtCodec.putU32(a, 12, maxCallGas);
        a[16] = (byte) vm;
        a[17] = (byte) order;
        return Bytes32.wrap(a);
    }
}
