package io.xdag.net.message.chain;

import io.xdag.chain.da.DaSample;
import io.xdag.net.message.Message;
import io.xdag.net.message.MessageCode;

/** {@code 0x21 DA_SAMPLE_REPLY}. */
public class DaSampleReplyMessage extends Message {

    private final DaSample.Reply reply;

    public DaSampleReplyMessage(DaSample.Reply reply) {
        super(MessageCode.DA_SAMPLE_REPLY, null);
        this.reply = reply;
        this.body = DaSample.encodeReply(reply);
    }

    public DaSampleReplyMessage(byte[] body) {
        super(MessageCode.DA_SAMPLE_REPLY, null);
        this.reply = DaSample.decodeReply(body);
        this.body = body;
    }

    public DaSample.Reply reply() {
        return reply;
    }
}
