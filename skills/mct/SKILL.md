---
name: mct
description: >
  用 MCT 汉化 Minecraft 地图：抽取文本、翻译、校对、回填成品世界，并用补丁分发译文。
  当用户需要翻译/本地化 Minecraft 地图、提到 MCT 汉化 / 地图翻译 / mct project、
  报告漏翻，或要求编写/补充 MCT Pattern 时使用。
---

## 参考文件（按需读取，勿一次全读）

| 触发场景 | 文件 |
|---|---|
| 涉及 CLI 命令、`mct.toml`、缓存、路径、构建、预处理或补丁 | `references/workflow.md` |
| 翻译或校对环节（必读） | `references/translation.md` |
| 启用 `handle_gradient` 或处理渐变色文本 | `references/gradient.md` |
| 报告漏翻、编写或修改 pattern | 先读 `references/pattern-selection.md`，再按需读 `references/data_pointer.md`、`references/mcfunction.md`、`references/mcjson.md` |

## 核心约束

- 日志排查：加 `-V` 输出全部日志，或叠加 `-l Info -l Debug`（与 `-V` 互斥）。
- 验证成品译文：用 `mct kit export-snbt -i build -o <目录>` 后 `rg` 检索。**禁止**用 `diff -r build` 或逐字节对比 `.mca`（MCA header 含构建时间戳）；等价性比对看 `cache/*_extractions.json` 与 `cache/*_replacements.json` 与 `cache/build_mappings.json`。
- 除 `mct project init` 外，其余 `mct project` 子命令均需在项目目录内执行，或通过 `-D <项目目录>` 指定。
- `mappings.json` 格式为 `{源串: 译串 | null}`：键与值必须保持相同编码形态（外层引号、转义、数组结构），只替换可见文字；键写错不会报错，只会静默产出 0 组替换。
- 同串同译：同一源串在整张地图中只有一个译法。
- 保留原文写 `null`（视作已处理，不再进入 `missing.json`）；空串 `""` 表示替换为空，切勿混用。
- 默认由 agent 亲自逐条翻译与校对；用户报告漏翻前，**不要**主动扫描成品世界找漏译。

## 执行流程

### 1. 确认前提

1. 探测 CLI：
   ```bash
   mct --version
   ```
   输出形如 `0.0-SNAPSHOT built on <时间戳>`。不可用时先询问用户别名或 jar 路径；均无时从 GitHub 仓库（`https://github.com/iAkariAk/mct`）的 Actions CI artifacts 下载最新 `mct-cli` 解压（仅在本地已是 MCT 源码仓库时才考虑源码构建）。
2. 明确：**地图路径、项目目录、目标语言、语言风格、翻译模式**。
3. 翻译模式（用一行说明后让用户选择）：
   - **agent 翻译（默认）**：agent 直接维护 `mappings.json`。
   - **API 翻译**：`mct project translate` 批量翻译，agent 负责校对。
   - 仅当用户明确要求「省 token 方案」或指定 MTLX 时，才用 MTLX 替代 `mappings.json`。
4. **语言风格确认**：
   - 用户给出风格 → 记录下来，待 `init` 后写入 `mct.toml` 的 `[ai].literature_style`。
   - 用户仅给目标语言、未提风格 → 必须追问一次，不要默认套用轻小说风格。
   - 用户说「你定 / 随便」→ 先完成第 2、3 步拿到 `level.dat` 与抽取样本后再推断，并向用户说明推断结论与依据（允许否决）。

### 2. 初始化项目

```bash
mct project init <项目名> --from <地图目录> [--translation-engine=(ai|mt_tran_server|google|ajax_google|microsoft|azure|baidu|alibaba|youdao|deepl)] [-D <父目录>]
```

- 项目目录需持久化维护（包含 `mappings.json` / `terms.json`），不要建在临时目录。
- **禁止**把项目目录建在源地图内部，否则复制会递归。
- 若用户提供了地图发布页，抓取信息写入 `mct.toml` 的 `[map_info]`（`source`、`name`、`description`、`authors`、`version`、`minecraft_version`）。

### 3. 抽取原文（并确定风格）

```bash
mct project update
```

- 读取输出中的三路抽取计数（region / datapack / cext）及 `Missing N items` / `No new items found`。
- 读取 `<项目>/missing.json` 作为待译清单。
- 若第 1 步用户要求 agent 自定风格，此时按以下信号推断并写入 `[ai].literature_style`（写成具体条目，勿用空泛形容词）：
  1. 地图元信息：`mct kit convert -i <地图目录>/level.dat -if nbt -c gzip -of snbt -o level.snbt` 读取地图名与发布页信息。
  2. 原文样本：抽读 `missing.json`（或 `cache/all_texts.json`）判断题材、语气与体裁。
  3. 结构分布：成书/对话/告示牌多偏叙事；成就/物品名多偏机制说明。
  4. 文化背景：存在专名、宗教或文学引用时保持体裁相称。

### 4. 可选：术语与资源预处理

- **官方术语表**：仅当用户要求 100% 遵循原版官方译名时，才用 `mct kit official download` + `combine` 生成 `terms.json`。
- **固定不译专名**：工具、库/包名按原文写入 `terms.json`（`{"原文": "原文"}`）以保证跨批次一致；地图作者名按 `[map_info].authors` 规则原样保留、不翻译且不提取为术语。已有 `terms.json` 直接沿用。
- **图像等非文本资源**：走预处理（见 `references/workflow.md` 第七节）；严禁对 `mca` / `json` / `mcfunction` 等文本载体使用预处理。

### 5. 翻译

- **agent 翻译（默认）**：按 `references/translation.md` 规则与已定风格，将 `missing.json` 逐条写入 `mappings.json`：
  - 复制 `missing.json` 的键，就地替换可见文字，保持编码同构。
  - **先聚合显示单元再翻译**（旧式告示牌 `Text1..Text4`、书页、lore、拼字彩蛋），规则见 `references/translation.md` 第八节。
  - 不应翻译的条目值写 `null`；遇到规则无法定夺且影响观感的歧义时，停下来问用户。
  - 将稳定术语的最小完整语义核心写入 `terms.json`。
- **API 翻译**：按 `references/workflow.md` 第四节配置 `ai` 或 `api` 链路后运行 `mct project translate`，随后进入第 6 步校对。

完成后校验缺失项：

```bash
mct project check
```

完成判据：输出 `All texts were translated; no texts miss`。

### 6. 校对

按 `references/translation.md` 第九节检查清单核对 `mappings.json`：

- 需确认上下文时，用 `rg -F '<源串>' <项目>/cache/*_extractions.json` 反查 `pointer`。
- 重点排查：误翻机器标识（选择器非 `name` 字段、玩家账号名、资源 ID、UUID、命令关键字、控制码）、漏翻、结构损坏、占位符错绑、术语不一致。
- 单条修正改 `mappings.json`；术语级修正同步更新 `terms.json`。

### 7. 构建与验证

```bash
mct project build -l Error -l Warning
```

- 若存在 Warning/Error，汇报给用户决定是否忽略。
- 检查 `Generated N ... replacement groups`：若 `N` 为 0 或明显偏小，说明键未匹配，成品世界实际未翻译。
- `build/` 每次全量重建；手工改动必须落在 `src/`（改后重跑 `project update`）或 `mappings.json`。

### 8. 打包发布

先向用户确认直接分发成品地图是否存在版权纠纷：

- **无版权纠纷（分发成品）**：
  1. 若含图像等资源预处理，先确认已在 `build` **之前**执行过 `mct project preprocessing`（该命令只写 `cache/preprocessing.json`，不会更新已有 `build/`；后补预处理须重跑 `mct project build`）。
  2. 建临时目录，复制 `build/` 并重命名为地图名。
  3. 将 `mappings.json`、`terms.json` 放在临时目录中，与地图文件夹**同级**。
  4. 读取 skill 目录下的 `attachment/publish-info.md`，替换 `&&xx&&` 占位符后写入临时目录 `README.md`（与地图文件夹同级）。
  5. 打包临时目录为 zip 交付，清理临时目录。
- **存在版权纠纷（分发补丁）**：
  1. 若含资源预处理，先确认已执行 `mct project preprocessing` 生成 `cache/preprocessing.json`（该缓存缺失时 `patch` 不会打包预处理）。
  2. 执行 `mct project patch` 生成 `<补丁名>.mctp`。
  3. 读取 skill 目录下的 `attachment/patch-guidance.md`，替换 `&&xx&&` 占位符。
  4. 将 `.mctp` 与说明文件打包为 zip 交付。

> `attachment/*.md` 中以 `!` 开头的段落为生成指令，写入时须替换为实际生成内容；切勿混淆两个模板文件。

### 9. 按需分支

**分支 A：漏翻排查**（仅在用户报告漏翻时触发）
1. 用 `mct datapack extract` / `mct region extract` 加 `--disable-filter-*` 导出全量候选。若命中，按其 `DataPointer` 进入第 3 步。
2. 若未命中（`command` 与 `cext` 层无 `--disable-filter-*`）：数据包（压缩包先解压到临时目录）直接 `rg` 检索，重点看 `.mcfunction`；区块用 `mct kit export-snbt` 导出后 `rg` 检索。
   - 若确认是命令层未覆盖或位于默认不扫的文件 → 进入第 3 步补 pattern。
   - 若属解析失败或疑似工具 Bug → 整理诊断结论，建议用户在 `https://github.com/iAkariAk/mct` 反馈。
3. 按 `references/pattern-selection.md` 选层并编写 pattern，在 `mct.toml` 的 `[patterns]` 对应层引入（先跑 `mct test pattern -c` 避免与内置重复）。
4. 用 `mct test pointer` / `mct test command` 验证命中后，重跑 `update` → 翻译 → `build`。

**分支 B：查源码 / 查内置覆盖**（仅用户明确要求时触发）
- 优先使用 `mct test pattern -c` 查看内置集清单；需深入分析时优先读本地源码（`mct/src/commonMain/kotlin/mct/`），无本地源码再拉取仓库。

**分支 C：分享汉化至 GitHub**（仅用户明确要求时触发）

#### 首次提交
1. 探测 `gh`（确认已登录）、`git` 与 `nu` 是否可用；缺失时提示用户安装或登录。
2. 用 `gh repo fork https://github.com/iAkariAk/oh-my-caps --clone` 拉取到本地，基于地图名创建并切换新分支（分支名需去除空格及 `:`、`[` 等非法字符，用 `-` 连接）。
3. 将 MCT 项目目录复制到 `maps/<地图名>/`（**仅保留** `mct.toml`、`mappings.json`、`terms.json`、自定义 pattern 及 `preprocessing/`，排除 `src/`、`build/`、`cache/` 与 `.mctp`）。
4. 检查 `mct.toml` 的 `[map_info]` 是否包含 `source` 字段（缺失则向用户补全），然后在 omc 仓库根目录执行 `nu tools/clarify_toml.nu`。
5. 确认未暂存 `src/`、`build/`、`cache/` 与 `.mctp` 后，提交（commit message：`add: <地图名称>`）并推送分支。
6. 使用 `gh pr create` 向原 omc 仓库提 PR：
   - 标题：`地图名-作者名-地图版本-游戏版本`（优先从 `mct.toml` 的 `[map_info]` 读取，缺失项询问用户）
   - 正文：附上地图来源链接（`[map_info].source`）

#### 后续更新
- **原 PR 未合并**：同步更新 `maps/<地图名>/` 内文件（同样排除 `src/`、`build/`、`cache/` 与 `.mctp`），在根目录重跑 `nu tools/clarify_toml.nu`，在原分支提交（commit message：`update(<地图名称>): <变更内容>`）并推送。
- **原 PR 已合并**：先同步上游主分支，基于最新主分支新建分支，按上述步骤同步文件、提交并提新 PR。

## 停下来问用户的条件

仅当以下信息缺失且无法从仓库/CLI/地图数据获取时提问：
- CLI 探测不到且未提供路径/别名
- 目标语言、语言风格、地图路径、项目目录未给定
- 同一源串的歧义明显影响观感且规则无法定夺
- 是否需要 100% 遵循原版官方译名
- 地图体量巨大时，是否接受 `init` 与 `build` 各整份复制一次