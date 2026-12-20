package com.shinoaki.wowsreplay.shipdata.cli;

/** 编译管线异常：带可映射到进程退出码的 {@link ExitCode}。 */
public class ShipDataException extends Exception {

    private final ExitCode exitCode;

    public ShipDataException(ExitCode exitCode, String message) {
        super(message);
        this.exitCode = exitCode;
    }

    public ShipDataException(ExitCode exitCode, String message, Throwable cause) {
        super(message, cause);
        this.exitCode = exitCode;
    }

    public ExitCode exitCode() {
        return exitCode;
    }
}
