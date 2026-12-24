package com.shinoaki.wowsreplay.shipdata.compile;

import com.shinoaki.wowsreplay.core.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * {@code out/} 写盘：staging → 目录切换 → manifest 最后提交（06 文档 §3.2）。
 *
 * <p>所有文件先写进 {@code out/.staging-<id>/}；旧 {@code ships/}、{@code meta/} 移进
 * {@code out/.old-<id>/} 备份，再 rename staging 的两个目录进 {@code out/}，最后把候选中
 * manifest 原子 move 成 {@code out/manifest.json}（唯一提交点）。成功/失败都清理临时目录；
 * 失败时把旧目录移回。{@link #recover(Path)} 在每次 compile 开头清理崩溃残留。</p>
 */
public final class OutputWriter {

    private OutputWriter() {
    }

    /** 写出结果：输出字节总数（ships + meta + manifest）与被写出的文件数。 */
    public record Written(long bytes, int shipFiles, int metaTables) {
    }

    /**
     * 写一份完整（或局部）产物到 {@code targetDir}（一次性给定全部 ShipVo 的便捷入口）。
     *
     * @param targetDir 目标目录（正式 out，或 {@code <out>/.partial-<selector>}）
     * @param ships     待写出的 ShipVo（文件名 = id.json）
     * @param meta      meta 文件名（如 "ships-index.json"）→ 对象
     * @param manifest  候选 manifest（counts 等已填好）
     * @param pretty    true = 缩进 JSON
     */
    public static Written write(Path targetDir, List<com.shinoaki.wowsreplay.shipdata.emit.ShipVo> ships,
                                Map<String, Object> meta, com.shinoaki.wowsreplay.shipdata.emit.Manifest manifest,
                                boolean pretty) throws IOException {
        try (Stage stage = Stage.open(targetDir)) {
            for (var vo : ships) stage.writeShip(vo, pretty);
            stage.writeMeta(meta, pretty);
            return stage.commit(manifest, pretty);
        }
    }

    /**
     * 流式写盘阶段：先建 staging；逐船 {@link #writeShip}（算一艘、写一艘，不攒全量 ShipVo）→
     * {@link #writeMeta} → {@link #commit}。try-with-resources 保证清理：未 commit 就 close 时
     * staging 被删、旧产物保持可读；已 commit 则清理 .old 备份。
     */
    public static final class Stage implements AutoCloseable {

        private final Path targetDir;
        private final Path staging;
        private final Path old;
        private final Path stagingShips;
        private final Path stagingMeta;
        private long bytes;
        private int shipFiles;
        private int metaTables;
        private boolean committed;
        private boolean keepBackup;

        private Stage(Path targetDir, Path staging, Path old, Path stagingShips, Path stagingMeta) {
            this.targetDir = targetDir;
            this.staging = staging;
            this.old = old;
            this.stagingShips = stagingShips;
            this.stagingMeta = stagingMeta;
        }

        /** 建 staging 目录（targetDir 不存在则创建）。 */
        public static Stage open(Path targetDir) throws IOException {
            Files.createDirectories(targetDir);
            String id = ProcessHandle.current().pid() + "-" + Long.toString(System.nanoTime(), 36);
            Path staging = targetDir.resolve(".staging-" + id);
            Path old = targetDir.resolve(".old-" + id);
            Path stagingShips = staging.resolve("ships");
            Path stagingMeta = staging.resolve("meta");
            Files.createDirectories(stagingShips);
            Files.createDirectories(stagingMeta);
            return new Stage(targetDir, staging, old, stagingShips, stagingMeta);
        }

        /** 写一条 ShipVo（文件名 = id.json）；写完后该对象可被回收。 */
        public void writeShip(com.shinoaki.wowsreplay.shipdata.emit.ShipVo vo, boolean pretty) throws IOException {
            byte[] json = jsonBytes(vo, pretty);
            Files.write(stagingShips.resolve(vo.id() + ".json"), json);
            bytes += json.length;
            shipFiles++;
        }

        /** 写 8 张 meta 表（文件名来自 key）。 */
        public void writeMeta(Map<String, Object> meta, boolean pretty) throws IOException {
            for (var e : meta.entrySet()) {
                byte[] json = jsonBytes(e.getValue(), pretty);
                Files.write(stagingMeta.resolve(e.getKey()), json);
                bytes += json.length;
                metaTables++;
            }
        }

        /** 写候选 manifest → 目录切换 → 原子提交 manifest；返回写出统计。 */
        public Written commit(com.shinoaki.wowsreplay.shipdata.emit.Manifest manifest, boolean pretty) throws IOException {
            byte[] manifestBytes = jsonBytes(manifest, pretty);
            Files.write(staging.resolve("manifest.json"), manifestBytes);
            bytes += manifestBytes.length;
            try {
                switchIn(targetDir, staging, old);
                committed = true;
            } catch (RollbackFailedException e) {
                keepBackup = true;
                throw e;
            }
            return new Written(bytes, shipFiles, metaTables);
        }

        @Override
        public void close() {
            try {
                Files.deleteIfExists(targetDir.resolve("manifest.json.tmp"));
            } catch (IOException ignored) {
                // 清理失败不影响结果
            }
            deleteRecursively(staging);
            if (!keepBackup) deleteRecursively(old);
        }
    }

    private static byte[] jsonBytes(Object value, boolean pretty) {
        String s = pretty ? JsonMapper.toPrettyJson(value) : JsonMapper.toJson(value);
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** 回滚失败：保留 .old-* 备份供人工恢复。 */
    static final class RollbackFailedException extends IOException {
        RollbackFailedException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** staging 已写好；把旧 ships/meta 移走、新目录换入、最后提交 manifest。 */
    private static void switchIn(Path out, Path staging, Path old) throws IOException {
        Path outShips = out.resolve("ships");
        Path outMeta = out.resolve("meta");
        boolean hadShips = Files.exists(outShips);
        boolean hadMeta = Files.exists(outMeta);
        boolean movedOldShips = false, movedOldMeta = false, movedNewShips = false, movedNewMeta = false;
        try {
            if (hadShips || hadMeta) Files.createDirectories(old);
            if (hadShips) {
                Files.move(outShips, old.resolve("ships"));
                movedOldShips = true;
            }
            if (hadMeta) {
                Files.move(outMeta, old.resolve("meta"));
                movedOldMeta = true;
            }
            Files.move(staging.resolve("ships"), outShips);
            movedNewShips = true;
            Files.move(staging.resolve("meta"), outMeta);
            movedNewMeta = true;

            // 唯一提交点：manifest 原子替换
            Path tmp = out.resolve("manifest.json.tmp");
            Files.copy(staging.resolve("manifest.json"), tmp, StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tmp, out.resolve("manifest.json"),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException notAtomic) {
                Files.move(tmp, out.resolve("manifest.json"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            // 回滚：移除已换入的新目录，把备份移回
            try {
                if (movedNewShips) deleteRecursively(outShips);
                if (movedNewMeta) deleteRecursively(outMeta);
                if (movedOldShips) Files.move(old.resolve("ships"), outShips);
                if (movedOldMeta) Files.move(old.resolve("meta"), outMeta);
            } catch (IOException re) {
                e.addSuppressed(re);
                throw new RollbackFailedException("回滚失败：备份保留在 " + old + "，请人工恢复", e);
            }
            throw e;
        }
    }

    /**
     * 启动时清理崩溃残留（06 §3.2 崩溃恢复）。
     *
     * <ul>
     *   <li>.staging-* 存在且其 manifest 与 out/manifest.json 逐字节相同 → 提交已发生，只清理；</li>
     *   <li>否则视为未提交：把 .old-* 里的 ships/meta 移回（若 out 里缺），删 staging / old；</li>
     *   <li>只有 .old-* 没有 staging：out 缺 ships/meta 时移回，否则删除。</li>
     * </ul>
     */
    public static void recover(Path out) throws IOException {
        if (!Files.isDirectory(out)) return;
        List<Path> children;
        try (Stream<Path> s = Files.list(out)) {
            children = s.sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
        }
        List<Path> stagings = new ArrayList<>();
        List<Path> olds = new ArrayList<>();
        for (Path p : children) {
            String n = p.getFileName().toString();
            if (!Files.isDirectory(p)) continue;
            if (n.startsWith(".staging-")) stagings.add(p);
            else if (n.startsWith(".old-")) olds.add(p);
        }
        boolean anyCommitted = false;
        for (Path staging : stagings) {
            Path stagedManifest = staging.resolve("manifest.json");
            Path liveManifest = out.resolve("manifest.json");
            boolean committed = Files.isRegularFile(stagedManifest) && Files.isRegularFile(liveManifest)
                    && sameBytes(stagedManifest, liveManifest);
            if (committed) {
                anyCommitted = true;
            } else {
                restoreDirs(out, olds);
            }
        }
        if (!anyCommitted) restoreDirs(out, olds);
        for (Path p : stagings) deleteRecursively(p);
        for (Path p : olds) deleteRecursively(p);
    }

    private static void restoreDirs(Path out, List<Path> olds) throws IOException {
        for (Path old : olds) {
            for (String name : new String[]{"ships", "meta"}) {
                Path backup = old.resolve(name);
                Path live = out.resolve(name);
                if (Files.exists(backup) && !Files.exists(live)) {
                    Files.move(backup, live);
                }
            }
        }
    }

    private static boolean sameBytes(Path a, Path b) throws IOException {
        return java.util.Arrays.equals(Files.readAllBytes(a), Files.readAllBytes(b));
    }

    /** 递归删除（不存在则忽略）。 */
    public static void deleteRecursively(Path p) {
        if (p == null || !Files.exists(p)) return;
        try (Stream<Path> walk = Files.walk(p)) {
            walk.sorted(Comparator.reverseOrder()).forEach(x -> {
                try {
                    Files.deleteIfExists(x);
                } catch (IOException ignored) {
                    // 尽力清理
                }
            });
        } catch (IOException ignored) {
            // 尽力清理
        }
    }
}
