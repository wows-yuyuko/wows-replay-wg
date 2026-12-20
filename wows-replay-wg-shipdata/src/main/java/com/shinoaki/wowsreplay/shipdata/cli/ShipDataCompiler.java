package com.shinoaki.wowsreplay.shipdata.cli;

/**
 * 编译管线库入口（CLI 与未来 {@code calc} 接口共用同一引擎）。
 */
public final class ShipDataCompiler {

    private ShipDataCompiler() {
    }

    /** 执行一次全量编译；P0 骨架阶段尚未实现。 */
    public static CompileReport compile(CompileOptions options) throws ShipDataException {
        throw new ShipDataException(ExitCode.COMPILE, "尚未实现：ShipDataCompiler.compile（P0 骨架）");
    }
}
