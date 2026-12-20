package com.shinoaki.wowsreplay.shipdata.pickle;

/** GameParams pickle 解码错误：带 byte offset 与 opcode，便于定位损坏位置。 */
public class PickleException extends RuntimeException {

    private final int offset;
    private final int opcode;

    public PickleException(String message, int offset, int opcode) {
        super(message + " (offset=" + offset + ", opcode=0x" + Integer.toHexString(opcode) + ")");
        this.offset = offset;
        this.opcode = opcode;
    }

    public PickleException(String message, int offset, int opcode, Throwable cause) {
        super(message + " (offset=" + offset + ", opcode=0x" + Integer.toHexString(opcode) + ")", cause);
        this.offset = offset;
        this.opcode = opcode;
    }

    public int offset() {
        return offset;
    }

    public int opcode() {
        return opcode;
    }
}
