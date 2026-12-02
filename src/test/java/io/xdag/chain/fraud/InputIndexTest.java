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
package io.xdag.chain.fraud;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

import io.xdag.chain.InMemoryKVSource;
import io.xdag.chain.anchor.AnchorBody;
import io.xdag.chain.anchor.CommitmentChain;
import io.xdag.chain.asset.AnchorRecord;
import io.xdag.chain.ext.ExtKind;
import io.xdag.chain.l1.ChainL1Batch;
import io.xdag.chain.l1.ChainL1Store;
import io.xdag.chain.l1.ChainRecord;
import io.xdag.chain.l1.InputRecord;
import io.xdag.chain.l1.InputStatus;

public class InputIndexTest {

    @Test
    public void aCallSitsAfterRewardsAndMessagesDeliveredAtThatHeight() {
        Bytes dest = id(1);
        Bytes src = id(2);
        ChainL1Store store = new ChainL1Store(new InMemoryKVSource());
        store.start();
        Bytes32 hash = Bytes32.repeat((byte) 7);
        ChainL1Batch batch = new ChainL1Batch();
        batch.putChain(dest, new ChainRecord(1L, Bytes32.ZERO, 1L, 0L, 1_000_000L, 0L));
        batch.putAnchor(src, 1L, body(10L).encode());
        batch.putAnchor(dest, 1L, body(1L).encode());
        batch.putCallCount(dest, 2L, 1L);
        batch.putInput(dest, 2L, 0L, new InputRecord(hash, ExtKind.CALL, InputStatus.OK, id(9)));
        store.commit(batch);

        CommitmentChain.Body commitment = new CommitmentChain.Body(
                java.util.List.of(new CommitmentChain.Segment(src.toArray(), 1L, 0L, 2L)), java.util.List.of());
        assertNull(InputIndex.locate(store, dest.toArray(), 0L, 2L, commitment, 0L));
        assertNull(InputIndex.locate(store, dest.toArray(), 0L, 2L, commitment, 2L));
        InputIndex.Call call = InputIndex.locate(store, dest.toArray(), 0L, 2L, commitment, 3L);
        assertEquals(hash, call.hash());
        assertEquals(2L, call.height());
        assertNull(InputIndex.locate(store, dest.toArray(), 0L, 2L, commitment, 4L));
    }

    @Test
    public void aSegmentOutsideTheRangeIsAPrefixAndABrokenSpanIsNotAnIndex() {
        Bytes dest = id(1);
        Bytes src = id(2);
        ChainL1Store store = new ChainL1Store(new InMemoryKVSource());
        store.start();
        ChainL1Batch batch = new ChainL1Batch();
        batch.putChain(dest, new ChainRecord(1L, Bytes32.ZERO, 1L, 0L, 1_000_000L, 0L));
        batch.putCallCount(dest, 1L, 1L);
        store.commit(batch);
        CommitmentChain.Body outside = new CommitmentChain.Body(
                java.util.List.of(new CommitmentChain.Segment(src.toArray(), 1L, 0L, 5L)), java.util.List.of());
        assertNull(InputIndex.locate(store, dest.toArray(), 0L, 1L, outside, 0L));
        InputIndex.Call missing = InputIndex.locate(store, dest.toArray(), 0L, 1L, outside, 5L);
        assertNull(missing.hash());
        assertEquals(1L, missing.height());

        CommitmentChain.Body broken = new CommitmentChain.Body(
                java.util.List.of(new CommitmentChain.Segment(src.toArray(), 1L, 4L, 1L)), java.util.List.of());
        assertNull(InputIndex.locate(store, dest.toArray(), 0L, 1L, broken, 0L));
    }

    private static AnchorBody body(long confirm) {
        return new AnchorBody(AnchorRecord.Status.CANONICAL, Bytes32.ZERO, Bytes32.ZERO, Bytes32.ZERO, 0L, 0L, 0L,
                confirm, Bytes32.ZERO, new byte[20], Bytes32.ZERO);
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
