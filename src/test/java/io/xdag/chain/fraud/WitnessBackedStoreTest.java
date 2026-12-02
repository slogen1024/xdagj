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

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.nio.ByteBuffer;
import java.util.List;

import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

import io.xdag.chain.exec.ChainLedger;
import io.xdag.chain.exec.state.SparseMerkleTree;
import io.xdag.chain.exec.state.StateTree;

public class WitnessBackedStoreTest {

    @Test
    public void rowsRebuildThePreStateRootWhenEachKeyMatchesTheBlob() {
        byte[] contract = fill(1);
        byte[] userKey = new byte[] {9, 8};
        byte[] value = new byte[] {7};
        Bytes32 key = ChainLedger.smtKey(Bytes.wrap(contract), userKey);
        StateTree tree = new StateTree();
        tree.put(key, value);
        assertEquals(tree.root(), WitnessBackedStore.root(List.of(new Witness.Row(key, blob(contract, userKey, value)))));
        assertEquals(SparseMerkleTree.emptyRoot(), WitnessBackedStore.emptyRoot());
        assertEquals(WitnessBackedStore.emptyRoot(), WitnessBackedStore.root(List.of()));
    }

    @Test
    public void aShortBlobOrAKeyThatDoesNotMatchTheBlobStopsTheRebuild() {
        byte[] contract = fill(1);
        byte[] userKey = new byte[] {1};
        byte[] raw = blob(contract, userKey, new byte[] {1});
        Bytes32 key = ChainLedger.smtKey(Bytes.wrap(contract), userKey);
        assertNull(WitnessBackedStore.root(List.of(new Witness.Row(key, new byte[] {1}))));
        assertNull(WitnessBackedStore.root(List.of(new Witness.Row(Bytes32.ZERO, raw))));
        ByteBuffer negative = ByteBuffer.allocate(24);
        negative.put(contract);
        negative.putInt(-1);
        assertNull(WitnessBackedStore.root(List.of(new Witness.Row(key, negative.array()))));
    }

    private static byte[] blob(byte[] contract, byte[] userKey, byte[] value) {
        ByteBuffer buf = ByteBuffer.allocate(20 + Integer.BYTES + userKey.length + value.length);
        buf.put(contract);
        buf.putInt(userKey.length);
        buf.put(userKey);
        buf.put(value);
        return buf.array();
    }

    private static byte[] fill(int b) {
        byte[] raw = new byte[20];
        raw[0] = (byte) b;
        return raw;
    }
}
