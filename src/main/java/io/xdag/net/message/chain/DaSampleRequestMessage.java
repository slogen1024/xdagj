package io.xdag.net.message.chain;

import io.xdag.chain.da.DaSample;
import io.xdag.net.message.Message;
import io.xdag.net.message.MessageCode;

/** {@code 0x20 DA_SAMPLE_REQUEST}. Fixed 52 bytes. */
public class DaSampleRequestMessage extends Message {

    private final DaSample.Request request;

    public DaSampleRequestMessage(DaSample.Request request) {
        super(MessageCode.DA_SAMPLE_REQUEST, DaSampleReplyMessage.class);
        this.request = request;
        this.body = DaSample.encodeRequest(request);
    }

    public DaSampleRequestMessage(byte[] body) {
        super(MessageCode.DA_SAMPLE_REQUEST, DaSampleReplyMessage.class);
        this.request = DaSample.decodeRequest(body);
        this.body = body;
    }

    public DaSample.Request request() {
        return request;
    }
}
