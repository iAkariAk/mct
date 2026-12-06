# 命令 Pattern 参考

`.mcfunction`、NBT `>#Command` 与 JSON 命令字符串共用以下四层 pattern：

| 层 | CLI 选项 | Pattern 类型 |
|---|---|---|
| 1 命令结构 | `--pattern-command` | `CommandExtractPattern` |
| 2 物品组件 | `--pattern-command-component` | `ComponentPattern` |
| 3 SNBT 数据 | `--pattern-command-data` | `DataPointerPattern` |
| 4 裸正则 | `--pattern-command-regex` | `CommandRegexPattern` |

另有两个**始终生效且不可关闭**的内置通道：
- **target selector `name=` 内在抽取**：抽取 `@p[name=foo]` / `@e[name="hello world"]` / `@p[name=!exclude]` 中的 `name` 值（与命令 pattern 重叠时丢弃内在切片）。校对时区分玩家账号名（保留）与已汉化实体 `CustomName`（同步翻译）。
- **递归子命令**：自动展开 `execute ... run <cmd>`、`return run <cmd>` 及 1.13 前 legacy `execute <entity> <x> <y> <z> [detect <x2> <y2> <z2> <block> <data>] <cmd>`（自动剥离前导 `/`），无需为 `execute`/`return` 写 pattern。

## 一、命令结构（`--pattern-command`）

每条规则包含 `command`、`pre`、`selector`、`post` 四字段（同命令下多条规则均贡献切片）。

### 最小写法示例（虚构命令名，勿重复编写内置命令）

```json
[
  {
    "command": "mymsg",
    "pre": { "type": "with_size", "size": 2 },
    "selector": { "type": "greedy", "position": 2 },
    "post": { "type": "any" }
  },
  {
    "command": "mycmd",
    "pre": {
      "type": "and",
      "conditions": [
        { "type": "with_size_in", "range": [3, 4] },
        { "type": "regex", "regex": "^mycmd (set|add)" }
      ]
    },
    "selector": {
      "type": "non_greedy",
      "positions": { "-1": { "type": "text_component_entire" } }
    },
    "post": {
      "type": "at",
      "position": 2,
      "condition": { "type": "none", "conditions": [{ "type": "equal", "content": "raw" }] }
    }
  }
]
```

### `PreCondition`

| `type` | 字段 | 行为 |
|---|---|---|
| `any` | — | 恒真 |
| `with_size` | `size: Int`, `strict: Boolean = false` | 非 strict 为下界（`>= size`，适合带空格拆词的贪心尾巴）；strict 为精确相等 |
| `with_size_in` | `range: [Int, Int]` | 参数个数落在闭区间内（适合含可选尾巴的命令） |
| `regex` | `regex: String` | 对整行 `containsMatchIn` |
| `and` / `or` / `none` | `conditions: List<PreCondition>` | 逻辑组合 |

词法器将 `[...]`、`{...}`、引号串各计为 1 个参数，无引号消息按空格拆词。

### `IndexSelector`（参数位置一律 1-based，支持负数从后往前数）

- `greedy`：`{"type": "greedy", "position": N}`。`0` 或 `1` 从首个参数起，`-1` 从末尾参数起。产出固定为 `plain_str`，且**跳过 `post` 条件**。
- `non_greedy`：`{"type": "non_greedy", "positions": {"2": ArgSelection | null}}`。字段名必须为 `positions`（非 `indexes`）；值为 `null` 等价于 `plain_entire`；位置给 `0` 会报错；`post` 在选择前生效。

### `ArgSelection`

| `type` | 字段 | 行为与产出 format |
|---|---|---|
| `plain_entire` | — | 整参纯文本 → `plain_str` |
| `text_component_entire` | — | JSON/SNBT 文本组件 → `json_str` / `snbt_str`（失败回退纯文本） |
| `snbt_entire` | — | 按 SNBT 解析并用 `--pattern-command-data` 过滤 |
| `with_info` | `format: FormatKind`, `syntax: SnbtSyntaxKind?` | 强制指定格式与外层词法形态 |
| `item_stack` | — | `id[组件]` 走 `--pattern-command-component`；`id{旧NBT}` 走 `--pattern-command-data`；裸 `id` 不抽 |
| `block_state` | — | `id[states]{snbt}` 走 `--pattern-command-data` |

- `FormatKind`：`plain_str` / `snbt_str` / `json_str` / `json_obj` / `nbt_obj`（引号切片时指引号内格式）。
- `SnbtSyntaxKind`：`Compound` / `List` / `SingleQuoteString` / `DoubleQuoteString` / `LiteralString`。

### `PostCondition`

`any`、`regex`（`regex`）、`contain`（`content`）、`equal`（`content`）、`at`（`position`, `condition`）、`and` / `or` / `none`（`conditions`）。内置集部分规则使用 Kotlin 编译期谓词，自定义 JSON 仅可用上述条件近似。

### 内置命令覆盖概要（权威清单以 `mct test pattern -c` 为准）

| 命令 | pre | selector | post 要点 |
|---|---|---|---|
| `say` / `me` / `teammsg` | any | greedy 0 | any |
| `tell` / `msg` / `w` / `kick` | with_size 2 | greedy 2 | any |
| `tellraw` | with_size 2 strict | `{2: text_component_entire}` | any |
| `title` | with_size 3 strict | `{3: text_component_entire}` | `cmd[2] != "times"` |
| `dialog` | with_size 3 strict | `{3: snbt_entire}` | `cmd[1] == "show"` 且为 compound |
| `bossbar` add / set name | with_size 3 / 4 strict | `{3 / 4: text_component_entire}` | `add` / `set ... name` |
| `scoreboard` objectives / players display | with_size 5..7 strict | `{5..7: text_component_entire}` | displayname / numberformat fixed / display name |
| `scoreboard` players set/add/remove/tag（legacy） | with_size_in 5..6 | `{-1: snbt_entire}` | 末参为 compound |
| `team` add / modify displayName/prefix/suffix | with_size 3 / 4 strict | `{3 / 4: text_component_entire}` | 对应子命令 |
| `data` modify entity/storage/block … set value | with_size 7 / 9 strict | `{7 / 9: text_component_entire}` | `modify ... set value` 且参数可解析为文本组件（`isSerializedTextComponent`） |
| `data` merge entity/storage/block | with_size 4 / 6 strict | `{4 / 6: snbt_entire}` | 末参为 compound |
| `blockdata` / `entitydata`（legacy） | with_size 4 / 2 | `{4 / 2: snbt_entire}` | 末参为 compound |
| `fill`（现代写法） | with_size_in 7..8 | `{7: block_state}` | 7 参，或第 8 参为 `outline`/`hollow`/`destroy`/`strict`/`replace`/`keep` |
| `fill`（现代 + replace） | with_size_in 9..10 | `{7: block_state}` | `cmd[8] == "replace"`，且 9 参或第 10 参为 `outline`/`hollow`/`destroy`/`strict` |
| `fill`（legacy） | with_size_in 8..10 | `{-1: snbt_entire}` | 末参为 compound |
| `give`（现代 / legacy） | with_size_in 2..3 / 3..5 | `{2: item_stack}` / `{-1: snbt_entire}` | any / compound |
| `setblock`（现代 / NBT&legacy） | with_size_in 4..5 / 4..7 | `{4: block_state}` / `{-1: snbt_entire}` | 对应模式 / compound |
| `summon` | with_size 5 strict | `{5: snbt_entire}` | any |
| `replaceitem` block / +replace mode（Bedrock 形态：槽位拆分 + components） | with_size 10 / 11 strict | `{10 / 11: with_info(json_str)}` | `cmd[1] == "block"` 且参数为 JSON |
| `replaceitem` block（legacy，1.13 前） | with_size 9 strict | `{-1: snbt_entire}` | `cmd[1] == "block"` 且末参为 compound |
| `replaceitem` block（1.13–1.16，单 `<slot>`） | with_size_in 6..7 | `{6: item_stack}` | `cmd[1] == "block"` |
| `replaceitem` entity / +replace mode（Bedrock 形态：槽位拆分 + components） | with_size 8 / 9 strict | `{8 / 9: with_info(json_str)}` | `cmd[1] == "entity"` 且参数为 JSON |
| `replaceitem` entity（legacy，1.13 前） | with_size 7 strict | `{-1: snbt_entire}` | `cmd[1] == "entity"` 且末参为 compound |
| `replaceitem` entity（1.13–1.16，单 `<slot>`） | with_size_in 4..5 | `{4: item_stack}` | `cmd[1] == "entity"` |
| `item`（17 条） | modify 5/7 strict；replace/fill/override from 9/11/13 strict；with 6..7 / 8..9 | `snbt_entire`（from/modify）或 `item_stack`（with） | modifier 非命名空间 ID |

## 二、物品组件（`--pattern-command-component`）

供 `item_stack` 的 `id[key=value]` 使用，省略命名空间默认 `minecraft`。`pattern` 为 `null` 时仅在该组件产出恰好 1 个切片时抽取；提供 `DataPointerPattern` 时按指针过滤。

```json
[
  { "namespace": "minecraft", "name": "custom_name" },
  { "namespace": "minecraft", "name": "lore", "pattern": { "type": "right", "right": ">#text" } }
]
```

内置 11 条：`attribute_modifiers`（equal `>#display>#value`）、`block_entity_data`（right `>#CustomName`）、`custom_name`/`description`/`item_name`/`lore`/`text_display`（均 `null`）、`sign_text_front`/`sign_text_back`（regex `^>#(?:filtered_)?messages$`）、`written_book_content`（regex `^>#(?:author|pages|title)(?:>#(?:filtered|raw))?$`）、`writable_book_content`（regex `^>#pages(?:>#(?:filtered|raw))?$`）。

注意：`--disable-builtin-command-component` 必须同时提供 `--pattern-command-component`，否则 panic。

## 三、SNBT 数据（`--pattern-command-data`）

使用与 NBT/mcjson 相同的 `DataPointerPattern`。`BuiltinCommandDataPatterns` 在共用组件集外额外包含：
- equal：`""`、`>#name`
- right：`>#text`、`>#CustomName`
- regex：`^>#(?:title|external_title)$`、`>#(?:yes|no|after_action|exit_action|actions>\d+)>#(?:label|tooltip)$`、`^>#body>\d+>#(?:contents|description)$`、`^>#dialogs>\d+>#(?:title|external_title)$`、`^>#inputs>\d+>#label$`

## 四、裸正则（`--pattern-command-regex`）

无内置集，直接对全文 `findAll` 并将切片追加到命令切片之后（不去重）：

```json
[
  {
    "regex": "minecraft:custom_name=('[^']+'|\\{[^}]+\\})",
    "groups": { "1": { "syntax": "SingleQuoteString" } }
  }
]
```

`groups` 为 `捕获组下标 -> {syntax?, format?} | null`（`0` 为全匹配；字段省略或为 `null` 时自动推断）。

## 五、验证

```bash
mct test command -i test.mcfunction --pattern-command my.json
mct test pattern -c
mct datapack extract -i <图> -o test.json --pattern-command my.json -V
```