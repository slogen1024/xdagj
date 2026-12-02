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
package io.xdag.chain.exec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import org.junit.Test;

public class ReentrantMarksTest {

    @Test
    public void theCustomSectionIsAListOfLittleEndianSelectors() throws Exception {
        byte[] wasm = module(section(ReentrantMarks.NAME, u32(0x11), u32(0x01000002)));
        assertEquals(Set.of(0x11, 0x01000002), ReentrantMarks.selectors(wasm));
    }

    @Test
    public void aMissingSectionOrANonModuleIsEmptyAndAShortPayloadIsRejected() throws Exception {
        assertTrue(ReentrantMarks.selectors(module(section("other", new byte[] {1, 2, 3, 4}))).isEmpty());
        assertTrue(ReentrantMarks.selectors(new byte[] {1, 2, 3}).isEmpty());
        byte[] odd = module(section(ReentrantMarks.NAME, new byte[] {1, 2, 3}));
        assertThrows(IllegalArgumentException.class, () -> ReentrantMarks.selectors(odd));
        assertThrows(IllegalArgumentException.class, () -> ReentrantMarks.selectors(module(new byte[] {(byte) 0x80})));
    }

    private static byte[] module(byte[] payload) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[] {0, 'a', 's', 'm', 1, 0, 0, 0});
        out.write(0);
        writeUleb(out, payload.length);
        out.write(payload);
        return out.toByteArray();
    }

    private static byte[] section(String name, byte[]... bodies) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] raw = name.getBytes(StandardCharsets.UTF_8);
        writeUleb(out, raw.length);
        out.write(raw);
        for (byte[] body : bodies) {
            out.write(body);
        }
        return out.toByteArray();
    }

    private static byte[] u32(int v) {
        return new byte[] {(byte) v, (byte) (v >>> 8), (byte) (v >>> 16), (byte) (v >>> 24)};
    }

    private static void writeUleb(ByteArrayOutputStream out, int value) {
        while (true) {
            if (value < 0x80) {
                out.write(value);
                return;
            }
            out.write((value & 0x7F) | 0x80);
            value >>>= 7;
        }
    }
}
