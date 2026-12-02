# MCJson Pattern 参考

用于数据包 `.json` 文件（`--pattern-mcjson-pattern`）。使用 `DataPointerPattern` 数组，按首个命中匹配。

## 一、解码与标准化

- 解码使用宽容配置 `MCJson`：支持单引号、注释（`//`、`/* */`）、尾逗号与非标准转义，解码时自动将引号外的注释丢弃、单引号转为双引号（字符串内部的 `/` 如 URL 保持不变）。
- 编写 pattern 时按标准 JSON 语法即可；回填会以紧凑标准 JSON 重新编码，不保留原注释与单引号。

## 二、JSON 树遍历与候选规则

| 节点 | 条件 | 产出候选 | `FormatKind` |
|---|---|---|---|
| 字符串叶子 | 总是 | 字符串本身 | 按内容推断（`json_str` / `snbt_str` / `plain_str`） |
| 对象 | **非空**且像文本组件（或简写 `{"":"text"}` 自动展开为 `{"text":"text"}`） | 整个对象 | `json_obj` |
| 数组 | **非空**且元素全为字符串、文本组件或嵌套列表 | 整个数组（**不再下探元素**） | `json_obj` |
| 其他原始值 | — | 不产出 | — |

- **对象判定「像文本组件」**：全部键都在文本组件字段表内，且除结构字段（`extra`、`with`、`hover_event`、`click_event`、`score`、`separator`、`player`、`shadow_color` 等）外的值均不是 map/collection。
- **容器路径**：数组一旦被判为文本组件列表（如 `Lore`、`pages`、`messages`），仅产出容器路径（`>#display>#Lore`），**不会**产出 `>#display>#Lore>0`。

## 三、内置 Pattern 目录

在 `CommonComponentPatterns`（见 `references/data_pointer.md` 第四节）之外，`BuiltinMCJsonPatterns` 额外包含：

| 类别 | pattern | 类型 |
|---|---|---|
| 成就 | `>#display>#title`、`>#display>#description` | right |
| 旧版物品（<1.20.5） | `>#display>#Name`（right）、`>#display>#Lore$`（regex） | right / regex |
| 实体与方块实体 | `>#CustomName` | right |
| 告示牌 | `>#(front\|back)_text>#messages$` | regex |
| 成书 | `>#pages`、`>#title`、`>#author` | right |
| 对话 | `>#external_title`（right）、`>#(?:yes\|no\|after_action\|exit_action\|actions>\d+)>#(?:label\|tooltip)$`（regex） | right / regex |
| 战利品表 / 物品修饰器 | `>#functions>\d+>#(name\|lore)$`、`>#functions>\d+>#entity>#name$`、`>#functions>\d+>#modifiers>\d+>#name$`、`>\d+>#lore` | regex |
| 战利品表 `set_nbt` | `>#functions>\d+>#tag$`（`kind = Structure(snbt_str, inherit_from: nbt)`） | regex |
| 描述（1.21+） | `>#description` | right |

## 四、回填与验证

回填按 `(数据包名, 包内路径)` 精确匹配文件，再按指针替换整个 `JsonObj` 容器或字符串叶子。

```bash
mct test pointer -k mcjson [-p my.json] [--no-builtin] '<指针>'
mct datapack extract -i <图> -o test.json --pattern-mcjson-pattern my.json -V
```