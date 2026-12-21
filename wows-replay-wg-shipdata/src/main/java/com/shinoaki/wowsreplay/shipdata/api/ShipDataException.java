package com.shinoaki.wowsreplay.shipdata.api;

/** 编译管线异常（库 API）：带错误类别；不再有进程退出码概念。 */
public class ShipDataException extends Exception {

    /** 错误类别：输入文件 / 编译或契约 / 输出写入。 */
    public enum Kind {
        INPUT, COMPILE, OUTPUT
    }

    private final Kind kind;

    public ShipDataException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public ShipDataException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
