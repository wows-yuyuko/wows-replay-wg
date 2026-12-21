package com.shinoaki.wowsreplay.shipdata.api;

/**
 * 编译管线库入口（wows-replay-wg-shipdata 被其它项目作为依赖引入时的门面）。
 *
 * <p>不提供 CLI。P0 只是骨架；P4 实现完整编译。想要单船内存计算可不经此入口，
 * 直接用 {@code ttx.Orchestrator.shipStats(...)} / {@code derived.Derived.core(...)}。</p>
 */
public final class ShipDataCompiler {

    private ShipDataCompiler() {
    }

    /** 执行一次 compile（GameParams.data → out/ 产物）；P0 骨架阶段尚未实现。 */
    public static CompileReport compile(CompileOptions options) throws ShipDataException {
        throw new ShipDataException(ShipDataException.Kind.COMPILE, "尚未实现：ShipDataCompiler.compile（P4）");
    }
}
