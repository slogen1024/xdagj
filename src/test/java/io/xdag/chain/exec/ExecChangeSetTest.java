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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.List;

import org.apache.commons.lang3.tuple.Pair;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class ExecChangeSetTest {

    @Test
    public void aCreatedKeyAndAnEmptyValueBothComeBackAbsent() {
        Bytes32 created = Bytes32.repeat((byte) 1);
        Bytes32 emptied = Bytes32.repeat((byte) 2);
        Bytes32 kept = Bytes32.repeat((byte) 3);
        Bytes32 dst = Bytes32.repeat((byte) 4);
        Bytes32 receipt = Bytes32.repeat((byte) 5);
        ExecChangeSet set = new ExecChangeSet(-1L, Bytes32.repeat((byte) 9),
                List.of(Pair.of(created, null), Pair.of(emptied, new byte[0]), Pair.of(kept, new byte[] {7, 8})),
                List.of(new ExecChangeSet.MmrCut(dst, 3)), List.of(dst), 2, List.of(receipt));
        ExecChangeSet back = ExecChangeSet.decode(set.encode());
        assertEquals(-1L, back.prevSeq);
        assertEquals(Bytes32.repeat((byte) 9), back.prevRoot);
        assertNull(back.state.get(0).getValue());
        assertNull(back.state.get(1).getValue());
        assertArrayEquals(new byte[] {7, 8}, back.state.get(2).getValue());
        assertEquals(3, back.mmr.get(0).oldSize());
        assertEquals(dst, back.mmr.get(0).dst());
        assertEquals(List.of(dst), back.sized);
        assertEquals(2, back.openings);
        assertEquals(List.of(receipt), back.receipts);
    }

    @Test
    public void aBadVersionAShortBlobOrTrailingBytesIsDropped() {
        assertNull(ExecChangeSet.decode(null));
        assertNull(ExecChangeSet.decode(new byte[10]));
        ExecChangeSet set = new ExecChangeSet(0L, Bytes32.ZERO, List.of(), List.of(), List.of(), 0, List.of());
        byte[] raw = set.encode();
        raw[0] = 2;
        assertNull(ExecChangeSet.decode(raw));
        byte[] extra = new byte[set.encode().length + 1];
        System.arraycopy(set.encode(), 0, extra, 0, extra.length - 1);
        assertNull(ExecChangeSet.decode(extra));
    }
}
