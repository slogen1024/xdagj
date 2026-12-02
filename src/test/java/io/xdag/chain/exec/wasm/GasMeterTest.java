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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import com.dylibso.chicory.runtime.TrapException;

public class GasMeterTest {

    @Test
    public void theLastUnitIsSpentAndARefundCannotGoBelowZero() {
        GasMeter meter = new GasMeter(10);
        meter.charge(4);
        meter.refund(1);
        assertEquals(3, meter.used());
        assertEquals(7, meter.left());
        meter.refund(100);
        assertEquals(0, meter.used());
        meter.refund(-5);
        assertEquals(0, meter.used());
        meter.charge(10);
        assertEquals(0, meter.left());
    }

    @Test
    public void runningOutConsumesTheLimitAndANegativeChargeTraps() {
        GasMeter meter = new GasMeter(10);
        meter.charge(3);
        TrapException oom = assertThrows(TrapException.class, () -> meter.charge(8));
        assertEquals("out of gas", oom.getMessage());
        assertEquals(10, meter.used());
        assertEquals(0, meter.left());
        assertThrows(TrapException.class, () -> new GasMeter(5).charge(-1));
        assertThrows(IllegalArgumentException.class, () -> new GasMeter(-1));
    }
}
