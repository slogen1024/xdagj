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
package io.xdag.chain.asset;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class SettlementJournalTest {

    @Test
    public void roundTripKeepsTheSixFields() {
        byte[] from = fill(1);
        byte[] to = fill(2);
        byte[] src = fill(3);
        byte[] dst = fill(4);
        byte[] raw = SettlementJournal.encode(from, to, -1L, src, dst, 9L);
        assertEquals(SettlementJournal.BYTES, raw.length);
        SettlementJournal.Record rec = SettlementJournal.decode(raw);
        assertArrayEquals(from, rec.from());
        assertArrayEquals(to, rec.to());
        assertEquals(-1L, rec.amount());
        assertArrayEquals(src, rec.src());
        assertArrayEquals(dst, rec.dst());
        assertEquals(9L, rec.index());
    }

    @Test
    public void aShortOrMissingBlobIsNotAJournal() {
        assertNull(SettlementJournal.decode(null));
        assertNull(SettlementJournal.decode(new byte[SettlementJournal.BYTES - 1]));
        assertNull(SettlementJournal.decode(new byte[SettlementJournal.BYTES + 1]));
    }

    private static byte[] fill(int b) {
        byte[] raw = new byte[20];
        for (int i = 0; i < raw.length; i++) {
            raw[i] = (byte) b;
        }
        return raw;
    }
}
