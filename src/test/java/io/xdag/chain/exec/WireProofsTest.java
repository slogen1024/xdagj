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

import java.nio.ByteBuffer;

import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

import io.xdag.chain.InMemoryKVSource;
import io.xdag.chain.exec.state.OutboxMap;
import io.xdag.chain.p2p.ChainPull;
import io.xdag.chain.p2p.ChainSubscriptions;
import io.xdag.chain.p2p.ProofBodies;
import io.xdag.chain.p2p.ProofKind;
import io.xdag.net.message.Message;
import io.xdag.net.message.chain.ChainProofReplyMessage;
import io.xdag.net.message.chain.ChainProofRequestMessage;

public class WireProofsTest {

    @Test
    public void aMatchingOutboxAsksForTheSegmentPastTheLocalMmr() {
        byte[] src = id(1);
        byte[] dst = id(2);
        Bytes32 dstId = ChainExecutor.chain32(dst);
        OutboxMap map = new OutboxMap();
        map.put(dstId, Bytes32.repeat((byte) 3), 4L);
        byte[] outbox = ProofBodies.encodeOutbox(map.proof(dstId));
        byte[] segment = new byte[] {9, 8};
        Script peer = new Script(outbox, segment);
        ChainPull pull = new ChainPull();
        pull.add(peer);
        ChainExecStore store = exec();
        SegmentProofs.Bodies bodies = WireProofs.fetch(pull, store, src, 1L, dst, map.root());
        assertArrayEquals(outbox, bodies.outbox());
        assertArrayEquals(segment, bodies.segment());
        assertEquals(ProofKind.SEGMENT, peer.lastKind);
    }

    @Test
    public void aMissingPullABadProofOrACaughtUpMmrDoesNotOpenASegment() {
        assertNull(WireProofs.fetch(null, exec(), id(1), 1L, id(2), Bytes32.ZERO));

        byte[] src = id(1);
        byte[] dst = id(2);
        Bytes32 dstId = ChainExecutor.chain32(dst);
        OutboxMap map = new OutboxMap();
        map.put(dstId, Bytes32.ZERO, 4L);
        byte[] outbox = ProofBodies.encodeOutbox(map.proof(dstId));
        ChainPull bad = new ChainPull();
        bad.add(new Script(new byte[] {9}, new byte[] {1}));
        SegmentProofs.Bodies junk = WireProofs.fetch(bad, exec(), src, 1L, dst, map.root());
        assertEquals(0, junk.segment().length);

        ChainPull wrong = new ChainPull();
        Script wrongPeer = new Script(outbox, new byte[] {1});
        wrong.add(wrongPeer);
        SegmentProofs.Bodies mismatch = WireProofs.fetch(wrong, exec(), src, 1L, dst, Bytes32.ZERO);
        assertEquals(0, mismatch.segment().length);
        assertNull(wrongPeer.lastKind);

        ChainExecStore caught = exec();
        ByteBuffer mmr = ByteBuffer.allocate(Integer.BYTES);
        mmr.putInt(4);
        caught.putMmr(ChainExecutor.chain32(src), dstId, mmr.array());
        ChainPull same = new ChainPull();
        Script samePeer = new Script(outbox, new byte[] {1});
        same.add(samePeer);
        SegmentProofs.Bodies held = WireProofs.fetch(same, caught, src, 1L, dst, map.root());
        assertEquals(0, held.segment().length);
        assertNull(samePeer.lastKind);

        ChainPull late = new ChainPull();
        late.add(new Script(outbox, null));
        assertNull(WireProofs.fetch(late, exec(), src, 1L, dst, map.root()));
    }

    private static ChainExecStore exec() {
        ChainExecStore store = new ChainExecStore(new InMemoryKVSource());
        store.start();
        return store;
    }

    private static byte[] id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return raw;
    }

    private static final class Script implements ChainPull.Peer {
        private final byte[] outbox;
        private final byte[] segment;
        private ProofKind lastKind;

        private Script(byte[] outbox, byte[] segment) {
            this.outbox = outbox;
            this.segment = segment;
        }

        @Override
        public ChainSubscriptions remote() {
            return ChainSubscriptions.all();
        }

        @Override
        public Message exchange(Message request) {
            ChainProofRequestMessage req = (ChainProofRequestMessage) request;
            if (req.kind() == ProofKind.OUTBOX_MAP) {
                return ChainProofReplyMessage.ok(req.requestId(), outbox);
            }
            lastKind = req.kind();
            if (segment == null) {
                return null;
            }
            return ChainProofReplyMessage.ok(req.requestId(), segment);
        }
    }
}
