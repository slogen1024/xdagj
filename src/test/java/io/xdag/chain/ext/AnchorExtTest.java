package io.xdag.chain.ext;

import static io.xdag.core.XdagField.FieldType.XDAG_FIELD_OUT;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.xdag.core.Address;
import java.util.ArrayList;
import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class AnchorExtTest {

    @Test
    public void v1FlagsStillRejectedBeforeSp6() {
        AnchorExt ext = sample(false);
        byte[] header = ext.encodeHeader().toArray();
        header[1] = 1;
        ExtResult<AnchorExt> decoded = AnchorExt.decode(Bytes32.wrap(header), ext.encodePayload(), links(ext), false);
        assertFalse(decoded.isOk());
        assertEquals(ExtError.RESERVED_NONZERO, decoded.error());
    }

    @Test
    public void braidRoundTrip() {
        AnchorExt ext = sample(true);
        ExtResult<AnchorExt> decoded = AnchorExt.decode(ext.encodeHeader(), ext.encodePayload(), links(ext), true);
        assertTrue(decoded.isOk());
        assertEquals(ext, decoded.value());
        ExtResult<AnchorExt> v1 = AnchorExt.decode(ext.encodeHeader(), ext.encodePayload(), links(ext), false);
        assertFalse(v1.isOk());
        assertEquals(ExtError.RESERVED_NONZERO, v1.error());
    }

    private static AnchorExt sample(boolean braid) {
        Bytes chain = Bytes.wrap(new byte[] {1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2});
        return new AnchorExt(chain, 3L, word(1), word(2), 1L, 0L, 0L, word(3), word(4), word(5),
                braid ? word(6) : null, braid ? word(7) : null);
    }

    /** Link fields are hashlows: the first eight bytes are zero, which is what {@code Address} stores. */
    private static Bytes32 word(int b) {
        byte[] raw = new byte[32];
        java.util.Arrays.fill(raw, 8, 32, (byte) b);
        return Bytes32.wrap(raw);
    }

    private static List<Address> links(AnchorExt ext) {
        List<Address> out = new ArrayList<>();
        out.add(new Address(ext.prevAnchor(), XDAG_FIELD_OUT, false));
        out.add(new Address(ext.mainBlock(), XDAG_FIELD_OUT, false));
        out.add(new Address(ext.commitmentHead(), XDAG_FIELD_OUT, false));
        if (ext.braidHead() != null) {
            out.add(new Address(ext.braidHead(), XDAG_FIELD_OUT, false));
        }
        return out;
    }
}
