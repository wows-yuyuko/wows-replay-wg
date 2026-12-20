package com.shinoaki.wowsreplay.shipdata.gameparams;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.InflaterInputStream;

/**
 * GameParams.data 文件层：读文件 → 字节逆序 → zlib 解压 → pickle 字节流。
 * 文件名不参与解码（{@code GameParams*.data} 一视同仁，只看内容）。
 */
public final class GameParamsFile {

    private GameParamsFile() {
    }

    /** 解压后的 pickle 字节流 + 文件/解压后大小（审计/性能用）。 */
    public record Content(byte[] pickle, long fileBytes, long inflatedBytes) {
    }

    public static Content read(Path file) throws GameParamsFormatException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new GameParamsFormatException("GameParams 文件不存在或不是文件: " + file);
        }
        byte[] raw;
        try {
            raw = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new GameParamsFormatException("读取失败: " + file + " (" + e.getMessage() + ")", e);
        }
        if (raw.length == 0) {
            throw new GameParamsFormatException("文件为空: " + file);
        }

        byte[] reversed = new byte[raw.length];
        for (int i = 0; i < raw.length; i++) {
            reversed[i] = raw[raw.length - 1 - i];
        }
        byte[] pickle;
        try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(reversed))) {
            pickle = in.readAllBytes();
        } catch (IOException e) {
            throw new GameParamsFormatException("inflate 失败（不是 GameParams.data 或已损坏）: " + file
                    + "，head=" + hexHead(reversed, 16) + " (" + e.getMessage() + ")", e);
        }
        if (pickle.length == 0) {
            throw new GameParamsFormatException("inflate 结果为空: " + file);
        }
        return new Content(pickle, raw.length, pickle.length);
    }

    static String hexHead(byte[] bytes, int n) {
        int len = Math.min(n, bytes.length);
        var sb = new StringBuilder(len * 2);
        for (int i = 0; i < len; i++) {
            sb.append(String.format("%02x", bytes[i] & 0xFF));
        }
        return sb.toString();
    }
}
