# Pattern 选层路由表

漏翻排查顺序：先定位文本所在文件，再确认它在文件内的形态，最后按层查阅对应参考编写 pattern。

## 第一步：按文件定位层

| 文本所在文件 | 抽取器 | Pattern 选项 |
|---|---|---|
| 数据包 `.json` | `datapack` / `project` | `--pattern-mcjson-pattern` |
| `.mcfunction` | `datapack` / `project` | 命令四层（见第二步） |
| 数据包 `.nbt` | `datapack` | `--pattern-nbt-pattern` |
| `region/*.mca`、`entities/*.mca`、`poi/*.mca` | `region` / `project` | `--pattern-nbt-pattern`（若字段为命令如 `Command`，走命令层） |
| `level.dat`、`data/*.dat` 等默认不扫的文件 | `cext` / `project` | `--pattern-cext` |

`.json`、`.mca`、`.nbt` 与命令内 SNBT 共用同一套 `DataPointer` 路径编码，仅对应 CLI flag 不同。

## 第二步：按形态定格式

| 形态 | 层 | 文件顶层格式 | 最小示例 |
|---|---|---|---|
| JSON 字符串值 / 文本组件容器 | `mcjson` | `List<DataPointerPattern>` | `[{"type":"right","right":"#display>#Name"}]` |
| NBT 文本组件（告示牌/CustomName/成书等） | `nbt` | `List<DataPointerPattern>` | `[{"type":"regex","regex":">#block_entities>\\d+>#(front\|back)_text>#messages$"}]` |
| 旧式告示牌（1.19 及更早 `Text1..4`） | `nbt` | `List<DataPointerPattern>` | 内置已覆盖（逐行命中，见 `references/translation.md` 第八节） |
| 命令参数（含 1.13 前 legacy 写法） | `command` | `List<CommandExtractPattern>` | 见 `references/mcfunction.md` 第一节（legacy 内置多已覆盖） |
| 命令物品组件 `id[custom_name=...]` | `command_component` | `List<ComponentPattern>` | `[{"namespace":"minecraft","name":"custom_name"}]` |
| 命令参数内 SNBT（`data merge` / `summon`） | `command_data` | `List<DataPointerPattern>` | `[{"type":"right","right":"#CustomName"}]` |
| 命令不规则语法 | `command_regex` | `List<CommandRegexPattern>` | `[{"regex":"name=('[^']+')","groups":{"1":{"syntax":"SingleQuoteString"}}}]` |
| 默认不扫的自定义文件 | `cext` | **单个 `CextPattern` 对象** | 见第三步 |

注意：仅 `cext` 为单个 JSON 对象，其余各层均为数组，不可混用。

## 第三步：`cext` 格式

`select` 对**相对地图根目录**的路径做全串正则匹配，首个命中生效：

```json
{
  "opt_in": [{ "type": "level_dat" }],
  "customs": [
    { "select": ".*\\.mcfunction", "kind": { "type": "mcfunction" } },
    { "select": "myconfig\\.json", "kind": { "type": "mcjson" } }
  ]
}
```

- `opt_in` 可选，元素须为对象（如 `{"type":"level_dat"}`，写成字符串会报错）。内置预设包括 `level_dat`（gzip NBT，抽 `>#>#Data>#LevelName`）与 `player_dat`。
- `kind.type` 可选值：
  - `mcjson`：`patterns`（默认继承 `mcjson` 层）
  - `mcfunction`：`command` / `commandData` / `commandRegex`（默认继承对应层）
  - `nbt`：`compression`（`none`/`gzip`/`zlib`）、`patterns`（默认继承 `nbt` 层）
  - `snbt`：`patterns`（默认继承 `nbt` 层）
- 自定义 `patterns` 支持叠加（`{"type":"custom","patterns":[...],"inherit_from":"mcjson"}`）或纯继承（`{"type":"inherit_from","inherit":"mcjson"}`）。

## 第四步：验证与防重复

**严禁重复编写内置已有规则**：
- `command` 层：`has_builtin = true` 时重复写内置命令规则会导致同一切片被抽两次，回填或 `build` 阶段直接抛 `IllegalArgumentException: Not allow to overlap range between A..B and A..B`。
- DataPointer 三层（`nbt` / `mcjson` / `command_data`）：按「首个命中」取用，重复规则会被 first-match 吞掉而不会重复抽取或报错，但仍属错误配置。

动手前务必先核对内置集，改完立即验证：

```bash
mct test pattern -c
mct test pointer -k (mcjson|region) -p my.json '<指针>'
mct test command -i test.mcfunction --pattern-command my.json
```

验证通过后写入 `mct.toml` 的 `[patterns]` 对应层，重跑 `project update` → 翻译 → `build`。

## 排查速查

| 症状 | 原因 |
|---|---|
| 指针正确但抽不出 | 选错层（如把 JSON 指针给了 `--pattern-nbt-pattern`） |
| 数组只抽到第一项 | 文本组件数组须匹配容器路径（`>#pages`），而非 `>#pages>0` |
| `>#Command` 抽不出 | 属命令字符串，须配命令层 pattern |
| 文件有文本但全量未扫 | 在默认扫描范围外，改用 `cext` |
| `build` 报 `Not allow to overlap range` | `has_builtin = true` 时在命令层重复写了内置规则 |