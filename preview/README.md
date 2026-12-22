# shipdata preview

一个**纯静态**的本地查看页：直接读编译产物 out/（manifest.json / meta/ships-index.json / ships/<id>.json），
用来看 stats.stock.rows、stats.stock.derived、view、blueprint、modules 等解析结果是否正确。
无 npm、无构建、无后端计算。

## 打开

在仓库根目录：

    python preview/serve.py

然后浏览器打开 **http://127.0.0.1:8000/preview/**
（python preview/serve.py 8080 可换端口。serve.py 只是把仓库根目录挂到 127.0.0.1 的 http.server，方便
页面 fetch ../out/；out/ 与 preview/ 的相对位置不要挪。）

## 页面能看什么

- 左栏：1246 艘船的列表，搜索（index / name / nation / id…）+ 舰种 / 国家 / 等级筛选；Enter 选第一艘。
- 右侧按船：
  - 头部：index、name（中文名，来自 zh_sg 语言表）、tier、species、nation、group、isPaperShip、id、cost、nextShips、链接到原始 JSON。
  - **view 行**：view.sections[].blocks[].rows[]，含 key / labelKey / qualifier（labelArgs）/ value / format / unit / positive。
  - **derived**：stats.stock.derived[]（stat / qualifier / value / unit / consumable）。
  - **stats rows**：stats.stock.rows[]（TtxStat 展平）。
  - **机组 / 空袭 / 深弹**：aircraft —— squadrons（4 机队槽 stock/升级 × planes × ordnance）、airStrikes（airSupport）、depthCharges（HP_* 发射器）。
  - **特殊能力**：specialAbilities —— combatInstructions（RageMode：duration/decay/modifiers/triggers）与 alternativeFireMode。
  - **防空扇区**：prioritySector —— 防空优先扇区 instantDamage / strength / duration / cooldown。
  - **blueprint**：blueprint JSON。
  - **modules / extras**：modules、extras、cost、nextShips JSON。
  - **raw JSON**：整条 ships/<id>.json。

## 重新生成 out/

out/ 不入 git。用 preview/compile.ps1 一键生成（编译 shipdata → 算依赖 classpath → 跑 preview/tools/CompileOut.java
→ 调 api.ShipDataCompiler.compile）：

    powershell -ExecutionPolicy Bypass -File preview\compile.ps1

默认读 temp\wows-data\data-15.10.0.0.13533378\live\GameParams.data、写 out\。
其它位置：

    powershell -ExecutionPolicy Bypass -File preview\compile.ps1 -GameParams D:\path\GameParams.data -Out out

脚本默认找本机 ~/.m2/wrapper/dists/apache-maven-3.9.9/.../bin/mvn.cmd，也可设环境变量 MVN 或传 -Mvn。

preview/tools/CompileOut.java 只是给库入口包了一层能直接跑的 main（正式库 API 仍是 ShipDataCompiler.compile）。

## 中文界面

- UI 文案、表头、标签均为中文；舰名/部件名/消耗品名用 `preview/i18n/ids-zh_sg.json`（从游戏 lang.json 的 zh_sg 抽出、只含 out 里用到的 7520 个 @IDS 键，含 RageMode 标题）解析，英文原文在 title 提示里。
- `preview/i18n.js`：`datatools.ship.labels.*` / `blocks.*` 的 116+22 个中文标签、舰种/国家/群组/单位的中文名（preview 本地词表；不是正式前端 i18n 包）。
- 33 个 `@IDS` 键在 zh_sg 里没有译文（多为测试船），回退显示原始 key。