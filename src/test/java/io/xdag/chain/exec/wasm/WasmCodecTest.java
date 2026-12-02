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
package io.xdag.chain.exec.wasm;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayOutputStream;

import org.junit.Test;

public class WasmCodecTest {

    @Test
    public void ulebAndSlebRoundTripTheWidthsTheInstrumenterWrites() throws Exception {
        assertArrayEquals(new byte[] {0}, leb(WasmCodecTest::writeU, 0));
        assertArrayEquals(new byte[] {(byte) 0x80, 0x01}, leb(WasmCodecTest::writeU, 128));
        assertArrayEquals(new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x0F},
                leb(WasmCodecTest::writeU, -1));
        assertEquals(128, WasmCodec.readUleb(leb(WasmCodecTest::writeU, 128), new int[] {0}));
        assertArrayEquals(new byte[] {0x40}, leb(WasmCodecTest::writeS, -64));
        assertArrayEquals(new byte[] {(byte) 0x80, 0x7F}, leb(WasmCodecTest::writeS, -128));
        assertArrayEquals(new byte[] {0x3F}, leb(WasmCodecTest::writeS, 63));
        ByteArrayOutputStream name = new ByteArrayOutputStream();
        WasmCodec.writeName(name, "xdag");
        assertArrayEquals(new byte[] {4, 'x', 'd', 'a', 'g'}, name.toByteArray());
    }

    @Test
    public void aTruncatedOrOverlongUlebIsRejected() {
        assertThrows(InvalidModuleException.class, () -> WasmCodec.readUleb(new byte[] {(byte) 0x80}, new int[] {0}));
        assertThrows(InvalidModuleException.class,
                () -> WasmCodec.readUleb(new byte[] {(byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80},
                        new int[] {0}));
    }

    private static byte[] leb(Writer writer, int value) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writer.write(out, value);
        return out.toByteArray();
    }

    private static void writeU(ByteArrayOutputStream out, int value) {
        WasmCodec.writeUleb(out, value);
    }

    private static void writeS(ByteArrayOutputStream out, int value) {
        WasmCodec.writeSleb(out, value);
    }

    private interface Writer {
        void write(ByteArrayOutputStream out, int value);
    }
}
