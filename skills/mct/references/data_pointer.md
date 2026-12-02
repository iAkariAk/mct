# DataPointer 与 Pattern 参考

`--pattern-mcjson-pattern`、`--pattern-command-data` 与 `--pattern-nbt-pattern` 共用本套路径寻址与匹配规则。

## 一、匹配模型

每个节点路径被编码为字符串，按顺序与 pattern 列表比对，**首个命中**生效（更具体的规则放前面）：

| `type` | 判定方式 |
|---|---|
| `equal` | 编码串完全等于 `value` |
| `right` | 编码串以 `right` 结尾（`endsWith`） |
| `regex` | 正则子串匹配（`containsMatchIn`，需锚定结尾时加 `$`） |

三者均支持 `negative: Boolean`（取反）与 `kind`（见第三节）。同一父路径的多子路径建议用 `|` 合并以减少回溯。

## 二、路径编码

| 编码 | 含义 |
|---|---|
| `>#key` | 进入 map/compound 的 `key` |
| `>N` | 进入 list/array 第 N 项 |
| `&>` / `&&` | key 名中的字面量 `>` / `&`（其余 `&x` 原样保留） |
| `""` | 空串指向根节点 |

注意：指针**禁止**以 `>` 结尾（源码会抛 `DataPointer cannot end with >`）。

示例：`>#display>#Name`、`>#block_entities>0>#CustomName`、`>#Entities>3>#CustomName`。

`right` 与 `regex` 边界对照：

| pattern | 命中 | 不命中 |
|---|---|---|
| `right`: `#display>#Name` | `>#display>#Name` | `>#display>#Name>#extra` |
| `right`: `#CustomName` | `>#display>#CustomName`、`>#Entities>0>#CustomName` | `>#CustomName>#extra` |
| `regex`: `#Entities>\d+>#CustomName$` | `>#Entities>0>#CustomName` | `>#Entities>0>#CustomName>#extra` |

## 三、`kind`（命中后解析方式）

| `kind` | 行为 |
|---|---|
| 省略（默认 `text`） | 整体作为文本 |
| `{"type": "command"}` | 作为命令交给命令抽取器（如 NBT 的 `>#Command`） |
| `{"type": "structure", "format": "...", "patterns": ...}` | 按 `format` 重新解析并递归抽取 |

`structure` 中 `format` 取值：`plain_str` / `snbt_str` / `json_str` / `json_obj` / `nbt_obj`（引号切片时描述引号内部格式）。`patterns` 支持：
- 纯继承：`{"type": "inherit_from", "inherit": "nbt"}`（可选 `nbt` / `mcjson` / `command_data`）
- 自定义或叠加：`{"type": "custom", "patterns": [...], "inherit_from": "nbt"}`（`inherit_from` 可省）

## 四、内置 NBT / Region 集

**`CommonComponentPatterns`（mcjson 与 NBT 共用）**：

```text
>#components>#(minecraft:)?custom_name(>#raw)?$
>#components>#(minecraft:)?item_name(>#raw)?$
>#components>#(minecraft:)?text_display(>#raw)?$
>#components>#(minecraft:)?description(>#raw)?$
>#components>#(minecraft:)?lore(>\d+>#raw)?$
>#components>#(minecraft:)?written_book_content>#(?:pages|title|author)(?:>\d+>#(?:raw|filtered))?$
>#components>#(minecraft:)?writable_book_content>#pages(?:>\d+>#(?:raw|filtered))?$
```

**`BuiltinNbtPatterns` 额外规则**：

| 目标 | pattern |
|---|---|
| 命令方块命令 | `Right(">#Command", kind = Command)` |
| 自定义名 | `Right(">#CustomName")` |
| 物品名 / 描述（legacy） | `Right(">#display>#Name")`、`Right(">#display>#LocName")`、`Right(">#display>#Lore")`、`Right(">#SkullOwner>#Name")`、`Right(">#SkullOwner>#LocName")`、`Right(">#SkullOwner>#Lore")` |
| 乐器描述 / 属性显示名 | `Regex("#instrument>#description$")`、`Regex("#attribute_modifiers>#modifiers>\d+>#display>#value$")` |
| 展示实体 | `Regex("(?:^\|>#Entities>\d+)>#(?:text\|description\|raw_text)$")` |
| 成书 | `Regex("(?:^\|>#Book>#tag)>#(title\|author\|pages\|display\|filtered_pages\|filtered_title)$")`、`Regex(">#tag>#(?:pages\|title\|author)$")` |
| 告示牌（1.20+） | `Regex(">#block_entities>\d+>#(?:front\|back)_text>#(?:filtered_)?messages(?:>\d+>#raw)?$")` |
| 命令方块反馈 / 方块实体描述 | `Regex(">#block_entities>\d+>#LastOutput$")`、`Regex(">#block_entities>\d+>#description$")` |
| 地图标记旗帜名 | `Right("#banners>#name")` |
| 旧版告示牌（逐行） | `Regex("(?:^\|>#TileEntities>\d+)>#Text\d$")`、`Regex(">#BlockEntityTag>#Text\d$")` |

注意：文本组件 compound（如 `{"text":"..."}`）会整体作为候选，pattern 匹配容器路径而非内部键。

## 五、验证

```bash
mct test pattern -c
mct test pointer -k (mcjson|region) [-p my.json] [--no-builtin] '<指针>'
```