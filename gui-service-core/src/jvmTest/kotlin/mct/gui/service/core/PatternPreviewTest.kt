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
import mct.gui.service.PatternNode
import mct.model.patch.FormatKind
import mct.pointer.DataPointerPattern
import mct.util.toRegex2
import mct.command.PostCondition.Companion as Post
import mct.command.PreCondition.Companion as Pre

class PatternPreviewTest : FunSpec({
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
