# MCT 工作流与 CLI 参考

若本文与 `mct <命令> --help` 冲突，以 CLI 实际输出为准。

## 一、调用 CLI

优先复用用户环境中的 `mct`（PATH 或 shell 别名）：

```bash
mct --version
```

不可用时询问用户别名或 jar 路径；均无时从 GitHub Actions CI artifacts 下载 `mct-cli`。仅在本地已是 MCT 源码仓库时才使用源码构建：

```bash
./gradlew :cli:shadowJar          # Windows: cmd /c gradlew.bat :cli:shadowJar
java -jar cli/build/libs/cli-0.0-SNAPSHOT-all.jar --version
```

- Gradle 缓存权限报错时直接重跑即可，勿改项目文件。
- `java -jar` 的 jna `WARNING: ... restricted method ...` 属正常噪声，可 `2>/dev/null` 过滤。
- fat jar 启动约 1–3 秒，避免在循环中反复调用。

## 二、`mct project` 全流程

```text
project init <名称> --from <地图目录> [-D <父目录>] [--translation-engine=(ai|mt_tran_server|google|ajax_google|microsoft|azure|baidu|alibaba|youdao|deepl)]
project download      按 map_info.source 下载地图并解压为 src/
project update        抽取文本，更新缓存与 missing.json
project check         重新计算并无条件覆写 missing.json
project preprocessing (可选) 解析 preprocessing/ 生成 cache/preprocessing.json
project term          (可选) AI 抽取术语写回 terms.json
project translate     (可选) 批量翻译产出 mappings.json
project build         复制 src -> build，应用预处理并回填译文
project patch         生成 .mctp 补丁
```

- `project init` 会删除目标目录中已有的 `src/`，且项目名不能包含 `/` 或 `\`。

### 目录布局

```text
<projectDir>/
  mct.toml
  src/                         源地图副本（init 时整份复制）
  mappings.json                {源串: 译串 | null}
  terms.json                   {原文术语: 译名}
  missing.json                 未译池（需 update/check 刷新）
  preprocessing/               (可选) 预处理 manifest 与素材
    preprocessing.json
  cache/
    all_texts.json             全量文本池 Set<String>
    region_extractions.json
    datapack_extractions.json
    cext_extractions.json
    preprocessing.json
    build_mappings.json        build 合并 MTLX 后的最终映射
    region_replacements.json
    datapack_replacements.json
    cext_replacements.json
  build/                       成品世界（每次 build 全量重建）
  <patch.name>.mctp
```

### `-D / --project-dir` 语义

| 子命令 | `-D` 指向 |
|---|---|
| `init` | **父目录**（在其下按项目名创建项目目录） |
| 其余所有子命令 | **项目目录本身**（含 `mct.toml`） |

推荐 `cd` 进项目目录后省略 `-D`。若报 `Source directory is not a valid Minecraft world`，优先检查 `-D` 是否传错层级（非 ASCII/空格/方括号路径均受支持）。

### 各步骤输入输出

| 步骤 | 读 | 写 |
|---|---|---|
| `init` | 源地图目录 | `mct.toml`、`src/` |
| `update` | `src/`、`mct.toml`、`mappings.json` | 三路抽取缓存、`cache/all_texts.json`、`missing.json`（**仅发现新项时写入**） |
| `check` | `cache/all_texts.json`、`mappings.json` | `missing.json`（**每次无条件覆写**，无缺失写 `[]`） |
| `preprocessing` | `preprocessing/` | `cache/preprocessing.json` |
| `term` | `missing.json`、`terms.json` | `terms.json` |
| `translate` | 三路抽取缓存、`mappings.json`、`terms.json` | `mappings.json`、`terms.json` |
| `build` | `mappings.json`、三路抽取缓存、`mct.toml`、`cache/preprocessing.json` | `build/`、`cache/*_replacements.json`、`cache/build_mappings.json` |
| `patch` | `mappings.json`、三路抽取缓存、`cache/preprocessing.json` | `<name>.mctp` |

- `translate` / `build` / `patch` 依赖抽取缓存，缺失时会报错 `No extractions found in cache. Run project update first.`。
- 校验是否还有未译项务必用 `check`（`update` 在无新项时不会清理陈旧的 `missing.json`）。
- 两次构建等价性比对：对比 `cache/*_extractions.json`、`cache/*_replacements.json` 与 `cache/build_mappings.json`（均逐字节稳定），勿比对 `build/`。

## 三、`mct.toml` 配置

`project init` 只写出非 null 字段；其余可选字段按需手动补充：

```toml
name = "demo"
data_version = 3953        # project init 自动写入
version = "..."            # 可选
description = "..."        # 可选
mappings = "mappings.json"
mtlx = "..."               # 可选；启用后在 build 时覆盖 mappings 同键译文
terms = "terms.json"
pretty_json = true

[patterns]                 # 每层 { patterns = [...], has_builtin = true }
nbt = { patterns = [], has_builtin = true }
mcjson = { patterns = [], has_builtin = true }
command = { patterns = [], has_builtin = true }
command_data = { patterns = [], has_builtin = true }
command_component = { patterns = [], has_builtin = true }
command_regex = []
cext = []

[map_info]
name = "..."               # 可选
description = "..."        # 可选
source = "..."             # 可选，地图发布页 URL
version = "..."            # 可选，地图版本
minecraft_version = "..."  # 可选，游戏版本
authors = []               # 非空时：作者名原样保留，不译且不提术语

[ai]
api_url = "https://api.openai.com/v1/" # 支持 @环境变量名
token = "@ENV_VAR"                     # 支持 @环境变量名
model = "gpt-4o"                       # 支持 @环境变量名
use_stream_api = true
token_threshold = 2048
literature_style = """..."""
target_language = "简体中文"
static_check = false       # 仅影响 CLI 内置提示词自检
temperature = 1.0
handle_gradient = false
http_logging = false
thinking_output = false
extra_prompts = "..."      # 可选，追加到提示词末尾

[translation]
concurrency = 1            # 并发会削弱术语一致性，默认 1
concurrent_by_kind = false

[translation.engine]
type = "ai"
[translation.engine.value] # type 非 ai 时填 api 引擎配置

[mct]
parallelism = 128          # 抽取/回填/预处理的 IO 并发上限

[patch]
name = "..."               # 可选，默认跟随项目名
kind = "immediate"         # immediate | deferred
```

- `[patterns]` 语义：`has_builtin = true`（默认）时，列表层内置在前、自定义在后，**`command` 层自定义在前、内置在后**；`has_builtin = false` 时仅用自定义。同层多文件按顺序合并（`cext` 的 `opt_in` 与 `customs` 各自拼接）。不要重复编写内置已有规则。

## 四、翻译引擎与术语持久化

| 链路 | Token | 术语能力 | 适用场景 |
|---|---|---|---|
| agent 自翻（默认） | 否 | 手动维护 `terms.json` | 质量与上下文把控优先 |
| `ai`（OpenAI 兼容） | 是 | 有（`project term` + `terms.json`） | 批量自动翻译且重视术语 |
| `api`（见 4.2） | — | 无 | 按需选择 MTranServer / Google / AjaxGoogle / Microsoft / Azure / DeepL / Youdao / Baidu / Alibaba |

### 4.1 `ai` 链路

1. 向用户获取 **base URL、模型名、token**，勿猜测模型名（源码仅保证 URL 末尾带 `/`，不强制 `/v1/`）。
2. token 优先使用 `@环境变量名`；不确定流式支持时保持 `use_stream_api = true`。
3. 先用小样本测试 `project translate`，确认无 401/404 再跑全量。未配 token 时，`ai` 引擎的 `project translate` 与 `project term` 会直接报错（`api` 引擎按 4.2 配置凭证；MTranServer 无 token 也可用）。

### 4.2 `api` 链路

`type` 可选值及主要字段：

| type | 主要字段 | 批量 |
|---|---|---|
| `MTranServer` | `api_url`、`token?`、`concurrency` | 是 |
| `Google` | `api_key?`、`api_url` | 否 |
| `AjaxGoogle` | `api_url` | 否 |
| `Microsoft` | 无 | 否 |
| `Azure` | `subscription_key`、`region?`、`api_url` | 是 |
| `DeepL` | `auth_key` | 是 |
| `Youdao` | `app_id`、`app_key`、`api_url` | 是 |
| `Baidu` | `app_id`、`app_key`、`api_url` | 是 |
| `Alibaba` | `access_key_id`、`access_key_secret` | 是 |

所有 `api` 引擎共用 `config = { max_retry, source, target }`；语言码使用 BCP 47。`api_key` 留空时 `Google` 使用公开 key。

`project init --translation-engine` 使用对应小写名称（如 `google`、`mt_tran_server`）。

MTranServer 项目地址：`https://github.com/xxnuo/MTranServer`（默认端口 `8989`，环境变量 `MT_PORT` / `MT_API_TOKEN` / `MT_OFFLINE`）。

```toml
[translation.engine]
type = "MTranServer"       # 可选值见上表

[translation.engine.value]
api_url = "http://127.0.0.1:8989"    # 末尾不要带 /（请求时拼接 /translate/batch）
# token = "..."                      # 服务端设了 MT_API_TOKEN 时必填
config = { max_retry = 20, target = "zh-CN" } # source 留空即 auto；语言码统一使用 BCP 47
```

排障与语言码核对（MCT 统一使用 BCP 47，如 `zh-CN`/`zh-TW`/`en-US`，由引擎适配层转换）：

```bash
curl http://127.0.0.1:8989/health
curl http://127.0.0.1:8989/languages
```

注意：`api` 引擎无术语能力，且 `project term` 仍要求 AI token。

### 4.3 `terms.json` 维护

格式为 `{原文最小完整语义核心: 译名}`（文件名由顶层 `terms` 字段决定，默认 `terms.json`）。手动翻译或校对产生稳定术语时必须同步写入，以保证跨批次及后续切换引擎时的一致性。

## 五、独立抽取 / 回填命令组

| 命令组 | 作用 |
|---|---|
| `mct datapack extract\|backfill` | 数据包（`.json` / `.mcfunction` / `.nbt`） |
| `mct region extract\|backfill` | `.mca` 区域文件 |
| `mct cext extract\|backfill` | 按路径正则自定义抽取 |
| `mct kit ...` | 辅助工具集 |
| `mct patch create\|apply` | 补丁创建与应用 |
| `mct test pointer\|command\|pattern` | Pattern 验证 |

- `backfill` 遇到损坏或无法解码的 NBT 会直接失败，不会静默跳过。
- 非 `project` 模式下 `--cache-dir` 默认为当前目录，执行前确认工作目录。
- `datapack` / `region` / `cext` 的 `extract|backfill`、`patch create|apply`、`kit export-snbt` 均支持 `--parallelism <n>`（默认 128）。

### Pattern CLI 选项

| 选项 | 适用层 | 关闭内置 | 关闭过滤（全通诊断） |
|---|---|---|---|
| `--pattern-mcjson-pattern` | 数据包 JSON | `--disable-builtin-mcjson` | `--disable-filter-mcjson` |
| `--pattern-nbt-pattern` | region / NBT | `--disable-builtin-nbt` | `--disable-filter-nbt` |
| `--pattern-command` | 命令结构 | `--disable-builtin-command` | — |
| `--pattern-command-data` | 命令 SNBT | `--disable-builtin-command-data` | `--disable-filter-command-data` |
| `--pattern-command-component` | 命令物品组件 | `--disable-builtin-command-component` | — |
| `--pattern-command-regex` | 命令裸正则 | — | — |
| `--pattern-cext` | 自定义路径 | — | — |

合并语义：
- 给 `--disable-filter-*`：该层全量放行（`mcjson` 层会打印警告），忽略内置与自定义；**漏翻诊断用此项**。
- 只给 `--disable-builtin-*` 不给路径：`command` / `command_component` 直接 panic；`nbt` / `mcjson` / `command_data` 退化为不过滤（全通）。
- 给 `--disable-builtin-*` + 路径：仅用自定义。
- 仅给路径：内置 + 自定义（列表层内置在前；`command` 层自定义在前）。

## 六、`mct kit` 常用工具

| 命令 | 用途 |
|---|---|
| `kit export-snbt -i <图> -o <目录>` | 导出全部区块 NBT 为可读 SNBT |
| `kit export-scheme -K (command\|data_pointer\|command_regex) -o <文件>` | 导出 pattern JSON Schema |
| `kit text-pool flatten -i <抽取> -o <池> --kind (datapack\|region) [--simply]` | 抽取组转文本池 |
| `kit text-pool unflatten -i <抽取> -m <映射> -o <替换组>` | 映射转替换组 |
| `kit translate` | 单次 AI 翻译（不走 project 缓存结构） |
| `kit term-extract` | 单次术语抽取 |
| `kit mtlx translate -m <mtlx> -p <池> -o <映射>` | MTLX 映射文本池 |
| `kit mtlx generate -i <池或映射> -s (pool\|mapping) -o <mtlx>` | 生成 MTLX 模板 |
| `kit official download -mv <版本> -o <目录>` | 下载官方语言文件 |
| `kit official combine -f <源语言文件> -t <目标语言文件> -o <术语表>` | 合并两个官方语言 JSON 文件为术语表（零 token；`-f`/`-t` 为文件路径，非语言码） |
| `kit replace-all -i <抽取> -o <输出> -r <文本>` | 将所有抽取结果替换为同一文本（调试用） |
| `kit display text <文本组件> [-f (json\|snbt\|auto)]` | 终端高亮渲染单个文本组件 |
| `kit display file (mappings\|missing) -i <文件>` | 逐条高亮渲染译文/待译项 |
| `kit convert` | NBT / SNBT / JSON 互转 |
| `kit map view\|edit` | 地图画 `.dat` 与图片互转 |

### `kit convert` 与 `kit map` 要点

- `kit convert`：`-i` 输入文件（加 `-r` 时为正则，根目录由 `-id` 指定）；`-if`（默认 `auto`）；`-of`（`json`/`snbt`/`nbt`/`auto`）在单文件输出到带已知扩展名的路径时可省略，批量 `-r` 或 `-o` 指向已存在目录时必须显式指定；`-c`（`none`/`gzip`/`zlib`）读写共用，读 `level.dat` 必须加 `-c gzip`；另支持 `-z`（压缩级别 `1..9`）与 `-p`（美化输出）；批量 `-r` 下 `-o` 必须为目录。
  ```bash
  mct kit convert -i <地图目录>/level.dat -if nbt -c gzip -of snbt -o level.snbt
  mct kit convert -i '\.dat$' -r -id <地图目录> -of snbt -o out
  ```
- `kit map view`：与 `kit convert` 共用 `-i` / `-r` / `-id` / `-o` 批量输入开关，`-f`（`png`/`bmp`/`jpeg`/`gif`）必填。
- `kit map edit -i <地图.dat> -m <图片>`：不支持批量，**就地覆盖**，图片必须严格 `128x128`（有损色盘量化）。

## 七、资源预处理（`project preprocessing`）

仅用于**非文本二进制资源**（贴图、图标、字体、地图画等）。**严禁**对 `mca` / `level.dat` / `data/*.dat` / `json` / `mcfunction` 等文本载体使用预处理。

在 `<projectDir>/preprocessing/preprocessing.json` 中声明：

```json
{
  "ordered": [
    { "type": "add_file", "target": "build/assets/pic.png", "source": "preprocessing/assets/pic.png" },
    { "type": "remove_file", "target": "build/assets/junk.txt" }
  ],
  "unordered": [
    { "type": "patch_binary", "target": "build/assets/pic.png", "source": "preprocessing/assets/pic.png" }
  ]
}
```

- `ordered` 串行执行，`unordered` 并发执行。
- 操作类型：`add_file`（写入）、`remove_file`（递归删除）、`patch_binary`（二进制差分，推荐用于图像）、`patch_text`（仅限不归 MCT 管的纯文本）；`patch_*` 要求 `target` 已存在。
- **路径陷阱**：`source` 与 `target` 均相对**进程工作目录（CWD）**解析，而非世界根目录。
  - `project build` 时 CWD 为项目根，修改成品世界需写 `build/...`（写成裸路径会报 `File not found`，写成 `src/...` 会改到源副本）。
  - **补丁分发注意**：若该预处理随 `project patch` 分发，需确认对方 `patch apply` 时的 CWD 与 `target` 路径一致，避免硬编码 `build/` 导致玩家端路径错位。
- 执行 `mct project preprocessing`（`update` 也会顺带执行）生成 `cache/preprocessing.json`；`build` 与 `patch apply` 均在回填前应用预处理。`preprocessing/` 目录不存在时跳过且不报错；存在但某条操作失败时报错中止。

## 八、补丁分发（`project patch` / `mct patch`）

```bash
# 项目内生成（输出 <项目>/<名称>.mctp）
mct project patch

# 脱离项目生成（同样支持 --pattern-* 与 --disable-builtin-* 选项）
mct patch create -i <地图目录> -m <mappings.json> -o <补丁.mctp> \
  [--pattern-* ...] [-k (immediate|deferred)] [-f (mctp|json|cbor)] [--validation|--no-validation]

# 应用补丁（就地修改，建议先备份）
mct patch apply -i <地图目录> -p <补丁.mctp> [-f (mctp|json|cbor)] \
  [--validation-strategy=(Failure|Warning|Ignore)]
```

- **形态**：`immediate`（默认）内含预计算替换组，应用最稳；`deferred` 存 pattern 与 mapping，体积更小但要求应用端能复现抽取。
- **格式**：`mctp`（默认，`MCTP` magic/version 头 + zlib NBT 二进制容器，分发首选）、`json`（可读可审阅）、`cbor`。创建与应用 `-f` 须一致。
- **校验**：默认开启 `--validation`（整图 SHA1 校验）。应用策略默认 `Failure`（发现 `Missing` / `Redundant` / `Unmatched` 即拒绝），可选 `Warning` 或 `Ignore`。

## 九、Pattern 验证

```bash
mct test pattern [--pattern-* ...] [-c]                    # 打印合并后的全部 pattern
mct test pointer -k (mcjson|region) [-p <pattern>] [--no-builtin] '<指针>'
mct test command -i <mcfunction 文件> [--pattern-* ...]     # 高亮命中范围
```

## 十、关键避坑清单

1. **批量编辑 `mappings.json` 只改值**：按键重建会覆盖已有译文，修改前对照 `cache/build_mappings.json` 或先备份。
2. **MTLX 优先级高于 `mappings.json`**：配置了 `mtlx` 时，`build` 会用 MTLX 结果覆盖同键译文。
3. **`build/` 每次全量重建**：先递归删除再复制 `src/`，切勿直接修改 `build/`。
4. **CLI 与 `mct.toml` 的 pattern 语义区分**：CLI 的 `--disable-builtin-*` 表示「关内置、仅用自定义」且 `command` / `command_component` 须配路径；`mct.toml` 的 `has_builtin = false` 同义且无需额外路径。`mct.toml` 不支持 `--disable-filter-*` 全通诊断模式，全量抽取请直接用 CLI。