package com.shinoaki.wowsreplay.shipdata.cli;

/** CLI 退出码（06 文档 §4.4）。 */
public enum ExitCode {
    OK(0),
    /** 参数错误（含危险 {@code --out}）。 */
    USAGE(2),
    /** 输入文件错误：不存在/空/解压失败/pickle 非法/顶层不支持。 */
    INPUT(3),
    /** 编译或契约自检失败。 */
    COMPILE(4),
    /** 输出写入失败（磁盘/权限/rename）。 */
    OUTPUT(5);

    private final int code;

    ExitCode(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }
}
