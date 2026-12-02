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
package io.xdag.chain.anchor;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

import io.xdag.chain.InMemoryKVSource;
import io.xdag.chain.asset.AnchorRecord;
import io.xdag.chain.l1.ChainL1Batch;
import io.xdag.chain.l1.ChainL1Store;
import io.xdag.chain.l1.ChainRecord;

public class DueSegmentsTest {

    private static final long WINDOW = 64L;

    @Test
    public void aCanonicalAnchorIsDueOnceDelayHasElapsedAndACursorDropsIt() {
        Bytes dst = id(1);
        Bytes early = id(2);
        Bytes late = id(3);
        ChainL1Store store = store(dst, 2L);
        commit(store, batch -> {
            batch.putAnchor(early, 1L, body(AnchorRecord.Status.CANONICAL, 10L).encode());
            batch.putAnchor(late, 4L, body(AnchorRecord.Status.CANONICAL, 11L).encode());
            batch.putAnchor(dst, 9L, body(AnchorRecord.Status.FINAL, 1L).encode());
            batch.putAnchor(id(4), 1L, new byte[] {1});
        });
        List<DueSegments.Due> due = DueSegments.due(store, dst, 12L, WINDOW);
        assertEquals(1, due.size());
        assertArrayEquals(early.toArray(), due.get(0).src());
        assertEquals(1L, due.get(0).seq());
        assertTrue(DueSegments.due(store, dst, 11L, WINDOW).isEmpty());

        commit(store, batch -> batch.putCursor(dst, early, new SegmentCursor(0L, 1L).encode()));
        assertTrue(DueSegments.due(store, dst, 12L, WINDOW).isEmpty());
    }

    @Test
    public void whenDelayEqualsTheWindowOnlyAFinalAnchorIsDueAndOrderIsConfirmThenSource() {
        Bytes dst = id(9);
        Bytes low = id(2);
        Bytes high = id(8);
        ChainL1Store store = store(dst, WINDOW);
        commit(store, batch -> {
            batch.putAnchor(high, 2L, body(AnchorRecord.Status.FINAL, 3L).encode());
            batch.putAnchor(low, 5L, body(AnchorRecord.Status.FINAL, 3L).encode());
            batch.putAnchor(low, 1L, body(AnchorRecord.Status.CANONICAL, 1L).encode());
            batch.putAnchor(id(4), 1L, body(AnchorRecord.Status.VOIDED, 1L).encode());
        });
        List<DueSegments.Due> due = DueSegments.due(store, dst, 3L + WINDOW, WINDOW);
        assertEquals(2, due.size());
        assertArrayEquals(low.toArray(), due.get(0).src());
        assertEquals(5L, due.get(0).seq());
        assertArrayEquals(high.toArray(), due.get(1).src());
    }

    @Test
    public void aMissingChainOrAWrappedReadyHeightIsNotDue() {
        Bytes dst = id(1);
        ChainL1Store missing = new ChainL1Store(new InMemoryKVSource());
        missing.start();
        commit(missing, batch -> batch.putAnchor(id(2), 1L, body(AnchorRecord.Status.FINAL, 1L).encode()));
        assertTrue(DueSegments.due(missing, dst, 100L, WINDOW).isEmpty());

        ChainL1Store wrapped = store(dst, 1L);
        commit(wrapped, batch -> batch.putAnchor(id(2), 1L, body(AnchorRecord.Status.FINAL, -1L).encode()));
        assertTrue(DueSegments.due(wrapped, dst, Long.MAX_VALUE, WINDOW).isEmpty());
    }

    private static ChainL1Store store(Bytes chain, long delay) {
        ChainL1Store store = new ChainL1Store(new InMemoryKVSource());
        store.start();
        commit(store, batch -> batch.putChain(chain, new ChainRecord(1L, Bytes32.ZERO, 1L, delay, 1_000_000L, 0L)));
        return store;
    }

    private static void commit(ChainL1Store store, java.util.function.Consumer<ChainL1Batch> fill) {
        ChainL1Batch batch = new ChainL1Batch();
        fill.accept(batch);
        store.commit(batch);
    }

    private static AnchorBody body(AnchorRecord.Status status, long confirm) {
        return new AnchorBody(status, Bytes32.ZERO, Bytes32.ZERO, Bytes32.ZERO, 0L, 0L, 0L, confirm, Bytes32.ZERO,
                new byte[20], Bytes32.ZERO);
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
