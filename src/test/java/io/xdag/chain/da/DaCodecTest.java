package io.xdag.chain.da;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.xdag.net.message.MessageFactory;
import io.xdag.net.message.chain.DaSampleReplyMessage;
import io.xdag.net.message.chain.DaSampleRequestMessage;
import java.util.Arrays;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.Test;

public class DaCodecTest {

    @Test
    public void sampleRoundTrip() throws Exception {
        byte[][] symbols = new byte[2][ReedSolomon.SYMBOL];
        symbols[0][0] = 1;
        symbols[1][0] = 2;
        byte[][] parity = ReedSolomon.parity(symbols);
        byte[][] back = ReedSolomon.recover(new byte[][] {symbols[1], parity[0]}, new int[] {1, 2}, 2);
        assertArrayEquals(symbols[0], back[0]);
        Bytes32 root = DaMerkle.root(symbols);
        assertTrue(DaMerkle.verify(root, 1, symbols[1], DaMerkle.proof(symbols, 1)));
        DaSample.Request request = new DaSample.Request(7L, root, 1, 9L);
        assertEquals(DaSample.REQUEST, DaSample.encodeRequest(request).length);
        DaSampleRequestMessage message = new DaSampleRequestMessage(request);
        DaSampleRequestMessage decoded = (DaSampleRequestMessage) new MessageFactory().create(message.getCode().toByte(),
                message.getBody());
        assertEquals(request, decoded.request());
        DaSample.Reply reply = new DaSample.Reply(7L, DaSample.OK, root, 1, symbols[1], DaMerkle.proof(symbols, 1));
        byte[] raw = DaSample.encodeReply(reply);
        assertEquals(reply.requestId(), DaSample.decodeReply(raw).requestId());
        assertArrayEquals(symbols[1], DaSample.decodeReply(raw).symbol());
        DaSampleReplyMessage replyMessage = new DaSampleReplyMessage(reply);
        DaSampleReplyMessage replyDecoded = (DaSampleReplyMessage) new MessageFactory().create(
                replyMessage.getCode().toByte(), replyMessage.getBody());
        assertEquals(DaSample.OK, replyDecoded.reply().status());
        assertEquals(DaSample.PRUNED, DaSample.decodeReply(DaSample.encodeReply(
                new DaSample.Reply(1L, DaSample.PRUNED, null, 0, null, java.util.List.of()))).status());
        assertEquals(352, Arrays.copyOf(symbols[0], ReedSolomon.SYMBOL).length);
    }
}
