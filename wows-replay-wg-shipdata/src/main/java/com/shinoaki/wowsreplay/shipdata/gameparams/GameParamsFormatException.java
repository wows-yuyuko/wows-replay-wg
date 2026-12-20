package com.shinoaki.wowsreplay.shipdata.gameparams;

/** GameParams 文件格式错误（文件缺失/空/解压失败/顶层不支持/实体非 dict）。 */
public class GameParamsFormatException extends Exception {

    public GameParamsFormatException(String message) {
        super(message);
    }

    public GameParamsFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
