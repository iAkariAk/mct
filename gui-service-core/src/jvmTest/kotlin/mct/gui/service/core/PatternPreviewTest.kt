package mct.gui.service.core

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import mct.MCTPattern
import mct.cext.CextFormatKind
import mct.cext.CextPattern
import mct.cext.CextPatternEntry
import mct.command.CommandExtractPattern
import mct.command.CommandRegexPattern
import mct.command.GroupInfo
import mct.command.IndexSelector
import mct.gui.service.*
import mct.model.patch.FormatKind
import mct.pointer.DataPointerPattern
import mct.util.toRegex2
import mct.command.PostCondition.Companion as Post
import mct.command.PreCondition.Companion as Pre

class PatternPreviewTest : FunSpec({
    test("nested draft conditions filter the whole greedy slice and tolerate missing arguments") {
        val source = """[{
            "command":"say",
            "pre":{"type":"and","conditions":[{"type":"with_size_in","range":[1,3]},
                {"type":"none","conditions":[{"type":"regex","regex":"blocked"}]}]},
            "selector":{"type":"greedy","position":1},
            "post":{"type":"or","conditions":[{"type":"at","position":3,"condition":{"type":"equal","content":"ok"}},
                {"type":"and","conditions":[{"type":"equal","content":"hello world"},
                    {"type":"at","position":-1,"condition":{"type":"equal","content":"world"}}]}]}
        }]"""
        val samples = listOf("say hello world", "say nope", "say a b ok", "say blocked b ok", "say", "say a b ok d")
        samples.map { PatternSlot.Command.tryDraft(source, it).map { hit -> hit.substringAfter('\n') } } shouldBe
                listOf(listOf("hello world"), emptyList(), listOf("a b ok"), emptyList(), emptyList(), emptyList())
    }

    test("invalid nested conditions are rejected before saving") {
        val cases = listOf(
            """{"type":"or","conditions":[]}""",
            """{"type":"at","position":0,"condition":{"type":"any"}}""",
            """{"type":"none","conditions":[{"type":"regex","regex":"["}]}""",
        )
        cases.map { post ->
            val source =
                """{"command":"say","pre":{"type":"any"},"selector":{"type":"greedy","position":1},"post":$post}"""
            runCatching { PatternSlot.Command.previewRule(Json.parseToJsonElement(source)) }.isFailure
        } shouldBe listOf(true, true, true)
    }

    test("all draft types match their sample without writing a file") {
        val failures = PatternSlot.entries.mapNotNull { slot ->
            val sample = when (slot) {
                PatternSlot.Command, PatternSlot.CommandRegex -> "say hello"
                PatternSlot.Cext -> "level.dat"
                PatternSlot.CommandComponent -> "custom_name"
                else -> ">#Name"
            }
            runCatching {
                val doc = PatternDocument(slot, null)
                slot.tryDraft(doc.encode(listOf(slot.newRule())), sample).isNotEmpty() shouldBe true
            }.exceptionOrNull()?.let { "$slot · ${it.message}" }
        }
        failures shouldBe emptyList()
    }

    test("editing customs preserves Cext presets, unknown keys and rule order") {
        val source =
            """{"opt_in":[{"type":"level_dat"}],"extra":42,"customs":[{"select":"a","kind":{"type":"snbt"}}]}"""
        val doc = PatternDocument(PatternSlot.Cext, source)
        val rows = listOf(PatternSlot.Cext.newRule()) + doc.rules
        val output = doc.encode(rows)
        val reopened = PatternDocument(PatternSlot.Cext, output)
        reopened.presets shouldBe doc.presets
        reopened.rules shouldBe rows
        output.contains("\"extra\": 42") shouldBe true
    }

    test("all editor templates decode and render with their rule layout") {
        val failures = PatternSlot.entries.mapNotNull { slot ->
            runCatching {
                val node = slot.previewRule(slot.newRule())
                node.layout shouldBe when (slot) {
                    PatternSlot.Command -> PatternNode.Layout.Flow
                    PatternSlot.CommandRegex -> PatternNode.Layout.Regex
                    PatternSlot.CommandComponent -> PatternNode.Layout.Tree
                    PatternSlot.Cext -> PatternNode.Layout.File
                    else -> PatternNode.Layout.Path
                }
            }.exceptionOrNull()?.let { "$slot · ${it.message}" }
        }
        failures shouldBe emptyList()
    }

    test("command branches and regex groups survive serialization in rule order") {
        val rule = CommandExtractPattern(
            "demo", Pre.Or(listOf(Pre.WithSize(2), Pre.Regex("foo"))),
            IndexSelector.NonGreedy(mapOf(-1 to null)), Post.At(1, Post.Equal("bar"))
        )
        val regex = CommandRegexPattern("(foo)".toRegex2(), mapOf(0 to null, 1 to GroupInfo(format = FormatKind.JsonStr)))
        val preview = MCTPattern(command = mapOf("demo" to listOf(rule)), commandRegex = listOf(regex)).preview()
        val sections = Json.decodeFromString<List<PatternNode>>(Json.encodeToString(preview))
        sections shouldBe preview
        val flow = sections.single { it.label == "Command" }.children.single().children.single()
        flow.children[0].children.single().children.map { it.value } shouldBe listOf("≥ 2", "foo")
        flow.children[1].children.single().label shouldBe "倒数第 1 个参数"
        flow.children[2].children.single().children.single().value shouldBe "bar"
        val groups = sections.single { it.label == "Command Regex" }.children.single().children
        groups.map { it.label } shouldBe listOf("组 0 · 完整匹配", "捕获组 1")
        groups.first().value.endsWith("自动推断") shouldBe true
        groups.last().value.endsWith(FormatKind.JsonStr.toString()) shouldBe true
    }

    test("disabled filters differ from empty lists and Cext resolves inherited paths") {
        val file = CextPatternEntry(".*", CextFormatKind.MCJson())
        val preview = MCTPattern(
            nbt = null, commandData = emptyList(),
            mcjson = listOf(DataPointerPattern.Right(">#name", negative = true)),
            cext = CextPattern(customs = listOf(file))
        ).preview().associateBy { it.label }
        preview.getValue("Region NBT").value shouldBe "不过滤 · 提取全部"
        preview.getValue("Command Data").value shouldBe "0 项"
        val inherited = preview.getValue("Cext").children.single().children.single()
        inherited shouldBe preview.getValue("MCJson")
        inherited.children.single().label shouldBe "非路径后缀"
    }
})
