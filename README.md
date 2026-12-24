# wows-replay-wg

World of Warships WG (Wargaming) server replay parser — pure Java, JDK 25.

## Architecture

4-layer pipeline aligned with the reference document:

```
Layer 0: ReplayFile    → file I/O, Blowfish-CBC decrypt, zlib decompress
Layer 1: Parser        → byte stream → framed packets { type, clock, payload }
Layer 2: PacketDecoder → Packet → semantic decode → DecodedPayload
Layer 3: BattleWorld   → DecodedPayload → ECS world (entities, resources, events)
```

## Module structure

| Module | Layer | Description |
|--------|-------|-------------|
| **wows-replay-wg-core** | 0-2 | Replay file I/O, Blowfish-CBC decrypt, zlib decompress, packet framing, type system (ArgType/ArgValue), entity specs, SPI interfaces, semantic decode (PacketDecoder/PropertyDecoder/PickleReader) |
| **wows-replay-wg-ingest** | 3 | ECS ingest: BattleWorld, EntityState, ReplayAnalyzer, BattleReport |
| **wows-replay-wg-dumper** | 4 | Replay dumper: minimap timeline extraction & JSON output (replay-dumper-minimap.md) |
| **wows-replay-wg-shipdata** | — | GameParams.data compiler → ship data artifacts (`out/`): decode → model → TTX card → derived → view ([docs/ship-data-pipeline/README.md](docs/ship-data-pipeline/README.md)) |

## Dependencies

```
wows-replay-wg-core        (zero internal deps)
    ↑
wows-replay-wg-ingest      (depends on core)
    ↑
wows-replay-wg-dumper      (depends on ingest)

wows-replay-wg-shipdata    (depends on core)   ← GameParams.data 编译管线（独立于回放链路）
                                            作为依赖库（jar）被其他项目引入；无 CLI、不挂 main
```

`wows-replay-wg-shipdata` 是 **library**：调用方添加 Maven 依赖后直接使用它的 Java API
（`ttx.Orchestrator` / `derived.Derived` / `api.ShipDataCompiler`）；不提供命令行入口。

> **版本兼容政策（shipdata）**：**只向前兼容，不考虑向后兼容** —— 产物/契约只跟当前 `GameParams.data` 快照自洽；不为旧 `out/`、旧字段、旧 `schema` 留兼容分支（详见 `docs/ship-data-pipeline/05-output-contract.md` §9）。
>
> **当前状态（2026-12-25）**：shipdata **P0–P5 ✅**（145 tests / 24 类；8 船 + 全量 1246 船 golden）；**技能 / 插件加成计算已移出 shipdata —— shipdata 仅提供数据源**（`equipment.json` 的 modifiers / `skills[].traits`、`modifier-meta.json` 的 op/base 等），折叠与应用由外部实现，见 `docs/ship-data-pipeline/09-progress-and-handoff.md` §10.19。P6（calc 接口 / 旧前端切换）未开始（已 re-scope）。`out/` 用 `preview/compile.ps1` 重新生成；本地预览 `python preview/serve.py` → http://127.0.0.1:8000/preview/ 。

Layer 3+ is optional — if you only need JSON output of decoded packets, depend on `core` only.

## Quick start

```java
import com.wows.replay.ReplayFile;
import com.wows.replay.ingest.ReplayAnalyzer;

// 1. Parse replay file
ReplayFile replay = ReplayFile.fromFile(Path.of("replay.wowsreplay"));

// 2. Full analysis -> JSON report (requires game data for entity specs)
var config = ReplayAnalyzerConfig.DEFAULT;
var analyzer = new ReplayAnalyzer.Builder()
    .specProvider(specProvider)
    .config(config)
    .build();
String report = analyzer.analyze(replay);

// 3. Doc-aligned battle report (replay-parser-battle-report.md into_report):
//    self_player / players / frags / match_result / durations, etc.
com.wows.replay.ingest.report.BattleReport report2 = analyzer.buildBattleReport(replay);

// 4. Read metadata only (skip decryption, very fast)
ReplayMeta meta = ReplayFile.metaFromFile(Path.of("replay.wowsreplay"));
```

## Build

```bash
cd wows-replay-wg
mvn clean compile      # compile
mvn test               # test
mvn package            # package
```

## Tech stack

- **JDK 25** — Records, Pattern Matching, Sealed Types, Switch Expressions
- **Jackson 3** — JSON serialization
- **JDK SunJCE** — Blowfish-CBC decryption (pluggable; falls back to BouncyCastle via `-Dwows.replay.cipher=bc`)
- **java.util.zip** — zlib decompression (JDK built-in)
- **Maven** — build management

## SPI interfaces

The following are abstract interfaces, no game install required:

- `EntitySpecProvider` — entity definition loading (connects to .def files from game data)
- `GameConstantsProvider` — game constant queries (consumable/battle stage/death cause names)
- `DefFileLoader` — abstract filesystem access for .def files

## Reference implementations

- [landaire/wows-toolkit](https://github.com/landaire/wows-toolkit) — Rust crate for reading/parsing World of Warships replay files (unpacking, decryption, packet decoding)
- [Monstrofil/replays_unpack](https://github.com/Monstrofil/replays_unpack) — Python library for unpacking World of Warships replays (widely used in the WoWS tooling ecosystem)

## Data source

- [wowsinfo/data](https://github.com/wowsinfo/data) — WoWS game data (ship stats, consumables, localisation) used for entity specs and constants

## Acknowledgements

Special thanks to [HenryQuan](https://github.com/HenryQuan) for development assistance.