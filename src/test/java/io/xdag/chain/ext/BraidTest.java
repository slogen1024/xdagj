package io.xdag.chain.ext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class BraidTest {

    @Test
    public void rejectsSelfHashCycle() {
        Bytes chain = id(1);
        Bytes32 prev = Bytes32.repeat((byte) 3);
        Bytes32 selfHash = Bytes32.repeat((byte) 9);
        AnchorExt anchor = anchor(chain, prev, Bytes32.repeat((byte) 4), Bytes32.repeat((byte) 6));
        Braid.Peer cycle = new Braid.Peer(chain, 3L, selfHash, Bytes32.repeat((byte) 8));
        assertFalse(Braid.self(anchor, Bytes32.repeat((byte) 8), selfHash, cycle));
    }

    @Test
    public void closedSetSameMainAndRoot() {
        Bytes a = id(1);
        Bytes b = id(2);
        Bytes32 prevA = Bytes32.repeat((byte) 3);
        Bytes32 prevB = Bytes32.repeat((byte) 4);
        Bytes32 preA = Bytes32.repeat((byte) 5);
        Bytes32 preB = Bytes32.repeat((byte) 6);
        Bytes32 main = Bytes32.repeat((byte) 7);
        Braid.Peer pa = new Braid.Peer(a, 3L, prevA, preA);
        Braid.Peer pb = new Braid.Peer(b, 3L, prevB, preB);
        Bytes32 root = Braid.root(List.of(pa, pb));
        AnchorExt aa = anchor(a, prevA, main, root);
        AnchorExt bb = anchor(b, prevB, main, root);
        Braid.Closure closure = Braid.close(List.of(pa, pb), chain -> chain.equals(a) ? aa : bb);
        assertTrue(closure.closed());
        assertFalse(closure.missing());
        Braid.Closure open = Braid.close(List.of(pa, pb), chain -> chain.equals(a) ? aa : null);
        assertFalse(open.closed());
        assertTrue(open.missing());
    }

    @Test
    public void voidRewindsEveryMember() {
        Braid.Peer a = new Braid.Peer(id(1), 4L, Bytes32.ZERO, Bytes32.ZERO);
        Braid.Peer b = new Braid.Peer(id(2), 4L, Bytes32.ZERO, Bytes32.ZERO);
        Braid.Peer fin = new Braid.Peer(id(3), 4L, Bytes32.ZERO, Bytes32.ZERO);
        List<Braid.Peer> back = Braid.rewind(List.of(a, b, fin), chain -> chain.equals(id(3)), id(1));
        assertEquals(2, back.size());
        assertEquals(id(1), back.get(0).chainId());
        assertEquals(id(2), back.get(1).chainId());
    }

    @Test
    public void getReadsPreStateOnly() {
        Bytes chain = id(1);
        Bytes key = Bytes.wrap(new byte[] {9});
        Map<Bytes, byte[]> pre = new HashMap<>();
        pre.put(key, new byte[] {1});
        Map<Bytes, byte[]> post = new HashMap<>();
        post.put(key, new byte[] {2});
        Map<Bytes, Map<Bytes, byte[]>> view = new HashMap<>();
        view.put(chain, pre);
        byte[] got = Braid.preState(view, chain, key);
        assertNotNull(got);
        assertEquals(1, got[0]);
        post.put(key, new byte[] {3});
        assertEquals(1, Braid.preState(view, chain, key)[0]);
        assertNull(Braid.preState(view, id(2), key));
        assertEquals(0, Braid.preState(view, chain, Bytes.wrap(new byte[] {8})).length);
    }

    private static AnchorExt anchor(Bytes chain, Bytes32 prev, Bytes32 main, Bytes32 braid) {
        return new AnchorExt(chain, 3L, Bytes32.repeat((byte) 1), Bytes32.repeat((byte) 2), 1L, 0L, 0L, prev, main,
                Bytes32.ZERO, braid, Bytes32.repeat((byte) 7));
    }

    private static Bytes id(int n) {
        byte[] raw = new byte[20];
        raw[19] = (byte) n;
        return Bytes.wrap(raw);
    }
}
