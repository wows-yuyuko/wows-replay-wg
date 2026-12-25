package com.shinoaki.wowsreplay.shipdata.api;

import com.shinoaki.wowsreplay.shipdata.build.ModifierCatalog;
import com.shinoaki.wowsreplay.shipdata.build.OptionExtractor;
import com.shinoaki.wowsreplay.shipdata.build.SkillGrid;
import com.shinoaki.wowsreplay.shipdata.build.TechTree;
import com.shinoaki.wowsreplay.shipdata.compile.ContractCheck;
import com.shinoaki.wowsreplay.shipdata.compile.MetaBundle;
import com.shinoaki.wowsreplay.shipdata.compile.OutputWriter;
import com.shinoaki.wowsreplay.shipdata.compile.ShipVoAssembler;
import com.shinoaki.wowsreplay.shipdata.derived.Derived;
import com.shinoaki.wowsreplay.shipdata.derived.DerivedRow;
import com.shinoaki.wowsreplay.shipdata.emit.Manifest;
import com.shinoaki.wowsreplay.shipdata.emit.ShipVo;
import com.shinoaki.wowsreplay.shipdata.emit.ShipsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFile;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsFormatException;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsIndex;
import com.shinoaki.wowsreplay.shipdata.gameparams.GameParamsRoot;
import com.shinoaki.wowsreplay.shipdata.gameparams.ParamType;
import com.shinoaki.wowsreplay.shipdata.model.Fields;
import com.shinoaki.wowsreplay.shipdata.model.IdsKeys;
import com.shinoaki.wowsreplay.shipdata.model.Param;
import com.shinoaki.wowsreplay.shipdata.model.Ship;
import com.shinoaki.wowsreplay.shipdata.model.ShipMapper;
import com.shinoaki.wowsreplay.shipdata.pickle.GameParamsPickleReader;
import com.shinoaki.wowsreplay.shipdata.ttx.ModifierBundle;
import com.shinoaki.wowsreplay.shipdata.ttx.Orchestrator;
import com.shinoaki.wowsreplay.shipdata.ttx.Selection;
import com.shinoaki.wowsreplay.shipdata.ttx.ShipStats;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 编译管线库入口（wows-replay-wg-shipdata 被其它项目作为依赖引入时的门面；06 文档）。
 *
 * <p>P4：{@code GameParams.data → out/}：manifest + ships/*.json + meta/*.json。
 * 命令行入口在 {@code cli.ShipDataCli}，只是这里的薄壳；失败用 {@link ShipDataException.Kind}（INPUT / COMPILE / OUTPUT）分类。
 * 同步、阻塞、无全局状态、不打印。</p>
 */
public final class ShipDataCompiler {

    private ShipDataCompiler() {
    }

    private static final String META_SHIPS_INDEX = "meta/ships-index.json";
    private static final String META_EQUIPMENT = "meta/equipment.json";
    private static final String META_SIGNALS = "meta/signals.json";
    private static final String META_TALENTS = "meta/talents.json";
    private static final String META_COMMANDERS = "meta/commanders.json";
    private static final String META_SKILL_GRID = "meta/skill-grid.json";
    private static final String META_MODIFIER_META = "meta/modifier-meta.json";
    private static final String META_TECH_TREE = "meta/tech-tree.json";

    /**
     * 执行一次 compile（GameParams.data → out/ 产物）。
     *
     * @throws ShipDataException INPUT（输入不可读/非法）、COMPILE（契约自检失败）、OUTPUT（写盘失败）
     */
    public static CompileReport compile(CompileOptions options) throws ShipDataException {
        validate(options);
        Path file = options.file();
        Path out = options.out().toAbsolutePath().normalize();
        List<String> only = options.only();
        boolean partial = !only.isEmpty();
        var timings = new LinkedHashMap<String, Long>();
        var warnings = new ArrayList<String>();

        // ── decode ────────────────────────────────────────────────────────
        long t = System.nanoTime();
        byte[] rawBytes;
        try {
            rawBytes = Files.readAllBytes(file);
        } catch (IOException e) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "读取输入文件失败: " + file, e);
        }
        if (rawBytes.length == 0) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "输入文件为空: " + file);
        }
        String sha256 = sha256(rawBytes);
        String version = (options.version() == null || options.version().isBlank())
                ? "gp-" + sha256.substring(0, 12) : options.version();
        String modifiedAt;
        try {
            modifiedAt = Files.getLastModifiedTime(file).toInstant().truncatedTo(ChronoUnit.SECONDS).toString();
        } catch (IOException e) {
            modifiedAt = null;
        }

        GameParamsFile.Content content;
        GameParamsPickleReader.Decoded decoded;
        Map<String, Object> base;
        try {
            content = GameParamsFile.read(file);
            decoded = GameParamsPickleReader.read(content.pickle());
            base = GameParamsRoot.baseDict(decoded.value());
        } catch (GameParamsFormatException | RuntimeException e) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "GameParams 解码失败: " + e.getMessage(), e);
        }
        timings.put("decode", ms(t));

        // ── index ─────────────────────────────────────────────────────────
        t = System.nanoTime();
        GameParamsIndex index;
        try {
            index = GameParamsIndex.build(base, warnings);
        } catch (GameParamsFormatException | RuntimeException e) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "GameParams 索引失败: " + e.getMessage(), e);
        }
        List<Param> shipParams = sortedShips(index);
        timings.put("index", ms(t));

        // 原始解码树（~700MB）是最大的一块内存：索引建好后立刻释放，不再留到 compile 结束。
        // 只保留后续还要用的两个标量（source 长度 / pickle 协议）。
        int rawSize = rawBytes.length;
        int pickleProtocol = decoded.protocol();
        content = null;
        decoded = null;
        base = null;
        rawBytes = null;

        // ── 选船 ──────────────────────────────────────────────────────────
        var selected = new LinkedHashSet<Long>();
        if (!partial) {
            for (Param p : shipParams) selected.add(p.id());
        } else {
            for (String selector : only) {
                Param hit = null;
                if (selector != null) {
                    try {
                        hit = index.byId(Long.parseLong(selector.trim()));
                    } catch (NumberFormatException ignored) {
                        // 不是 shipId，继续按 index 查
                    }
                    if (hit == null) hit = index.byIndex(selector);
                }
                if (hit == null || hit.type() != ParamType.SHIP) {
                    warnings.add("only selector 未匹配到 ship: " + selector);
                } else {
                    selected.add(hit.id());
                }
            }
        }

        // ── ships：实体 → stock 卡 → derived → ShipVo（逐船流式：算完即校验、写盘、丢弃）──
        var fields = new Fields(warnings);
        List<Ship> allShips = new ArrayList<>(shipParams.size());
        for (Param p : shipParams) allShips.add(ShipMapper.toShip(p, index, fields));

        // ── meta 表 ──────────────────────────────────────────────────────
        long tMeta = System.nanoTime();
        ModifierCatalog catalog = ModifierCatalog.standard();
        OptionExtractor.Result extracted = OptionExtractor.extract(index, catalog, warnings);
        var skillGrid = SkillGrid.table();
        var techTree = TechTree.build(index, warnings);
        var modifierMeta = catalog.toTableAll();
        var meta = new MetaBundle(extracted.equipment(), extracted.signals(), extracted.talents(),
                extracted.commanders(), skillGrid, modifierMeta, techTree, extracted.unknownModifiers());

        var shipsIndex = new ShipsIndex(ShipsIndex.SCHEMA, allShips.stream()
                .sorted(Comparator.comparingLong(Ship::id))
                .map(s -> new ShipsIndex.Entry(s.id(), s.index(), IdsKeys.ship(s.index()), s.tier(),
                        s.species(), s.nation(), s.group()))
                .toList());

        var metaFiles = new LinkedHashMap<String, Object>();
        metaFiles.put("ships-index.json", shipsIndex);
        metaFiles.put("equipment.json", extracted.equipment());
        metaFiles.put("signals.json", extracted.signals());
        metaFiles.put("talents.json", extracted.talents());
        metaFiles.put("commanders.json", extracted.commanders());
        metaFiles.put("skill-grid.json", skillGrid);
        metaFiles.put("modifier-meta.json", modifierMeta);
        metaFiles.put("tech-tree.json", techTree);
        long metaMs = ms(tMeta);

        // ── manifest ─────────────────────────────────────────────────────
        int stockFallbacks = 0, missingComponents = 0;
        for (String w : warnings) {
            if (w.startsWith("stockFallback:")) stockFallbacks++;
            else if (w.startsWith("missingComponent:")) missingComponents++;
        }
        var unknownEntityTypes = new TreeMap<String, Integer>(index.unmappedTypeCounts());
        var report = new Manifest.Report(unknownEntityTypes, extracted.unknownModifiers(),
                stockFallbacks, missingComponents);
        var counts = new Manifest.Counts(index.size(), shipParams.size(), selected.size(), 8, warnings.size());
        var metaPaths = new Manifest.Meta(META_SHIPS_INDEX, META_EQUIPMENT, META_SIGNALS, META_TALENTS,
                META_COMMANDERS, META_SKILL_GRID, META_MODIFIER_META, META_TECH_TREE);
        var manifest = new Manifest(
                Manifest.SCHEMA,
                version,
                Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                new Manifest.Source(file.getFileName().toString(), rawSize, sha256, modifiedAt,
                        pickleProtocol),
                counts,
                metaPaths,
                warnings.size() <= 50 ? List.copyOf(warnings) : List.copyOf(warnings.subList(0, 50)),
                report,
                partial ? Boolean.TRUE : null,
                partial ? List.copyOf(only) : null);

        try {
            ContractCheck.checkManifest(manifest, selected.size());
        } catch (ContractCheck.Violation e) {
            throw new ShipDataException(ShipDataException.Kind.COMPILE, "契约自检失败: " + e.getMessage(), e);
        }

        // ── 写盘（逐船流式：不再把 1246 个 ShipVo 全攒在内存里）──────────────
        Path target = partial ? out.resolve(".partial-" + partialDirName(only)) : out;
        t = System.nanoTime();
        try {
            Files.createDirectories(out);
            OutputWriter.recover(out);
            if (partial) OutputWriter.recover(target);
            try (var stage = OutputWriter.Stage.open(target)) {
                Set<Long> shipIds = new HashSet<>();
                long shipWriteNanos = 0;
                for (Ship ship : allShips) {
                    if (!selected.contains(ship.id())) continue;
                    ShipStats stats = Orchestrator.shipStats(ship, index);
                    Selection stock = Selection.stock(ship);
                    List<DerivedRow> derived = Derived.core(ship, stock, stats, ModifierBundle.identity(),
                            Derived.StockRanges.fromStockCard(stats), index, false, options.hardpointFacings());
                    ShipVo vo = ShipVoAssembler.assemble(ship, stats, derived, index);
                    try {
                        ContractCheck.checkShip(vo);
                    } catch (ContractCheck.Violation e) {
                        throw new ShipDataException(ShipDataException.Kind.COMPILE, "契约自检失败: " + e.getMessage(), e);
                    }
                    long tw = System.nanoTime();
                    stage.writeShip(vo, options.pretty());
                    shipWriteNanos += System.nanoTime() - tw;
                    shipIds.add(vo.id());
                }
                timings.put("ships", ms(t));
                timings.put("meta", metaMs);
                try {
                    ContractCheck.checkMeta(meta, shipIds, manifest, partial);
                } catch (ContractCheck.Violation e) {
                    throw new ShipDataException(ShipDataException.Kind.COMPILE, "契约自检失败: " + e.getMessage(), e);
                }
                long tWrite = System.nanoTime();
                stage.writeMeta(metaFiles, options.pretty());
                var written = stage.commit(manifest, options.pretty());
                timings.put("write", ms(tWrite) + shipWriteNanos / 1_000_000);
                return new CompileReport(version, counts, List.copyOf(warnings),
                        extracted.unknownModifiers(), timings, written.bytes());
            }
        } catch (IOException e) {
            throw new ShipDataException(ShipDataException.Kind.OUTPUT, "写入输出目录失败: " + target + " (" + e.getMessage() + ")", e);
        }
    }

    private static void validate(CompileOptions options) throws ShipDataException {
        if (options == null) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "CompileOptions 不能为 null");
        }
        Path file = options.file();
        if (file == null) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "CompileOptions.file 不能为 null");
        }
        if (!Files.exists(file)) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "输入文件不存在: " + file);
        }
        if (!Files.isRegularFile(file)) {
            throw new ShipDataException(ShipDataException.Kind.INPUT, "输入路径不是普通文件: " + file);
        }
        Path out = options.out();
        if (out == null) {
            throw new ShipDataException(ShipDataException.Kind.OUTPUT, "CompileOptions.out 不能为 null");
        }
        Path abs = out.toAbsolutePath().normalize();
        if (abs.getRoot() != null && abs.equals(abs.getRoot())) {
            throw new ShipDataException(ShipDataException.Kind.OUTPUT, "out 不能是文件系统根目录: " + abs);
        }
        if (abs.equals(Path.of(System.getProperty("user.home", "")).toAbsolutePath().normalize())) {
            throw new ShipDataException(ShipDataException.Kind.OUTPUT, "out 不能是用户主目录: " + abs);
        }
        if (Files.exists(abs) && !Files.isDirectory(abs)) {
            throw new ShipDataException(ShipDataException.Kind.OUTPUT, "out 是已存在的普通文件: " + abs);
        }
    }

    private static List<Param> sortedShips(GameParamsIndex index) {
        var byId = new LinkedHashMap<Long, Param>();
        for (Param p : index.all()) {
            if (p.type() == ParamType.SHIP) byId.putIfAbsent(p.id(), p);
        }
        var list = new ArrayList<>(byId.values());
        list.sort(Comparator.comparingLong(Param::id));
        return list;
    }

    private static String partialDirName(List<String> only) {
        if (only.size() == 1) {
            String s = only.get(0);
            if (s != null && s.matches("[A-Za-z0-9_.-]{1,64}") && !s.equals(".") && !s.equals("..")) return s;
        }
        return "s" + sha256(String.join("\n", only).getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0, 12);
    }

    private static long ms(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
