@file:Suppress("FunctionName")

package mct.command

import io.kotest.assertions.arrow.core.shouldNotRaise
import io.kotest.assertions.fail
import io.kotest.core.spec.style.FreeSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import mct.Logger
import mct.command.Expectation.Expect
import mct.model.patch.FormatKind
import mct.model.patch.SnbtSyntaxKind

data class CommandPatternCase(
    val name: String,
    val mcf: String,
    val expectedExtractions: List<ExtractionExpectation>? = null,
)

sealed interface Expectation<out T> {
    data class Expect<T>(val value: T) : Expectation<T>
    data object Ignore : Expectation<Nothing>
}

fun <T> Expectation<T>.matches(other: T): Boolean = when (this) {
    is Expect -> value == other
    Ignore -> true
}


data class ExtractionExpectation(
    val content: String,
    val format: Expectation<FormatKind>,
    val syntax: Expectation<SnbtSyntaxKind?>
) {
    fun matches(actual: StringIndicesWithSyntaxFormat) =
        content == actual.content && format.matches(actual.format) && syntax.matches(actual.syntax)
}

fun String.with(
    format: Expectation<FormatKind> = Ignore,
    syntax: Expectation<SnbtSyntaxKind?> = Ignore
) = ExtractionExpectation(this, format, syntax)

infix fun String.withFormat(format: FormatKind) =
    ExtractionExpectation(this, Expect(format), Ignore)

infix fun String.withSyntax(syntax: SnbtSyntaxKind?) =
    ExtractionExpectation(this, Ignore, Expect(syntax))


fun commandContentCase(
    name: String,
    mcf: String,
    vararg expectedContents: String,
) = CommandPatternCase(
    name = name,
    mcf = mcf,
    expectedExtractions = expectedContents.map {
        it.with()
    }.takeIf { it.isNotEmpty() },
)

fun commandCase(
    name: String,
    mcf: String,
    vararg expected: ExtractionExpectation,
) = CommandPatternCase(
    name = name,
    mcf = mcf,
    expectedExtractions = expected.asList(),
)

private fun parseMCFunction(mcf: String): List<MCCommand> =
    context(Logger.None) { parseCommands(mcf) }


private fun matchCmd(cmd: MCCommand) = shouldNotRaise {
    context(Logger.Console()) {
        extractTextFromCommand(cmd)
    }
}

fun List<CommandPatternCase>.test() {
    val errors = mapNotNull { case ->
        runCatching {
            val cmds = parseMCFunction(case.mcf)
            val matches = cmds.flatMap(::matchCmd)
            if (matches.isEmpty()) {
                error("No patterns matched for: ${case.mcf}")
            }
            case.expectedExtractions?.let { expected ->
                val actual = matches
                if (expected.size != actual.size || expected.zip(actual).any { [expected, actual] ->
                        !expected.matches(actual)
                    }
                ) {
                    error("expected extractions $expected, but actual extractions were $actual")
                }
            }
        }.exceptionOrNull()?.let { error ->
            "${case.name}: ${error.message ?: error.toString()}"
        }
    }

    if (errors.isNotEmpty()) {
        fail(
            buildString {
                appendLine("BuiltinCommandPatterns failures (${errors.size}/${size}):")
                errors.forEach { appendLine("- $it") }
            }
        )
    }
}


class CommandExtractPatternTest : FreeSpec({
    /**
     * Creates a simple mock MCCommand for unit testing conditions.
     */
    fun cmd(
        name: String = "test",
        vararg args: String,
        raw: String = args.joinToString(" ", prefix = "$name "),
    ): MCCommand {
        val argList = args.mapIndexed { _, content ->
            val start = raw.indexOf(content)
            val end = start + content.length - 1
            MCCommand.Arg(
                relativeIndices = start..end,
                indices = start..end,
                content = content
            )
        }
        return MCCommand(
            raw = raw,
            name = name,
            indices = 0..raw.length,
            args = argList
        )
    }

    "PreCondition" - {
        "Any matches everything" {
            PreCondition.Companion.Any.matches(cmd("say", "hello")) shouldBe true
            PreCondition.Companion.Any.matches(cmd("give", "@p", "diamond")) shouldBe true
        }

        "WithSize - non-strict (lower bound)" {
            val cond = PreCondition.Companion.WithSize(2)
            // non-strict: size <= args.size, i.e. the command needs at least `size` args
            cond.matches(cmd("say", "hello")) shouldBe false   // 1 arg < 2
            cond.matches(cmd("tell", "@p", "hi")) shouldBe true  // 2 args >= 2
            cond.matches(cmd("tell", "@p", "hi", "extra")) shouldBe true // 3 args >= 2
        }

        "WithSize - strict (==)" {
            val cond = PreCondition.Companion.WithSize(2, strict = true)
            cond.matches(cmd("tell", "@p", "hi")) shouldBe true
            cond.matches(cmd("tell", "@p", "hi", "extra")) shouldBe false
            cond.matches(cmd("say", "hello")) shouldBe false
        }

        "WithSizeIn" {
            val cond = PreCondition.Companion.WithSizeIn(1..3)
            cond.matches(cmd("tell", "@p", "hi")) shouldBe true
            cond.matches(cmd("tell", "@p", "hi", "extra")) shouldBe true
            cond.matches(cmd("say", "hello")) shouldBe true
        }

        "Regex matches raw command" {
            val cond = PreCondition.Companion.Regex("""\{.*text.*}""")
            cond.matches(cmd("tellraw", "@a", """{"text":"hello"}""")) shouldBe true
            cond.matches(cmd("say", "plain text")) shouldBe false
        }

        "And requires all conditions" {
            val cond = PreCondition.Companion.And(
                listOf(
                    PreCondition.Companion.WithSize(2),
                    PreCondition.Companion.Regex("""\{""")
                )
            )
            cond.matches(cmd("tellraw", "@a", """{"text":"hi"}""")) shouldBe true // 2 args, has '{'
            cond.matches(cmd("tellraw", "@a")) shouldBe false  // 1 arg, no '{'
            cond.matches(cmd("say", "hello", "world")) shouldBe false // 2 args but no '{'
        }

        "Or requires any condition" {
            val cond = PreCondition.Companion.Or(
                listOf(
                    PreCondition.Companion.Regex("text"),
                    PreCondition.Companion.WithSize(1, strict = true),
                )
            )
            cond.matches(cmd("say", """{"text":"hi"}""")) shouldBe true  // matches regex (1 arg too)
            cond.matches(cmd("say", "hi")) shouldBe true  // matches WithSize(1)
            cond.matches(cmd("say", "hi", "extra")) shouldBe false // 2 args (not strict=1) and no regex match
        }

        "None requires zero conditions match" {
            val cond = PreCondition.Companion.None(
                listOf(
                    PreCondition.Companion.Regex("text"),
                    PreCondition.Companion.Regex("json"),
                )
            )
            cond.matches(cmd("say", "hello")) shouldBe true
            cond.matches(cmd("say", """{"text":"hi"}""")) shouldBe false
        }
    }

    "IndexSelector" - {
        "Greedy constructs with position" {
            val selector = IndexSelector.Greedy(2)
            selector.position shouldBe 2
        }

        "Greedy constructs with reversed position" {
            val selector = IndexSelector.Greedy(-2)
            selector.normalizePosition(10) shouldBe 9
            selector.normalizePosition(100) shouldBe 99
        }

        "Greedy is not NonGreedy" {
            val selector: IndexSelector = IndexSelector.Greedy(0)
            (selector !is IndexSelector.NonGreedy) shouldBe true
        }

        "NonGreedy Special matches specific indices" {
            val selector = IndexSelector.NonGreedy(mapOf(1 to null, 3 to null))
            selector.matches(3, 1) shouldBe true
            selector.matches(3, 2) shouldBe false
            selector.matches(3, 3) shouldBe true
        }

        "NonGreedy Special matches specific reversed indices" {
            val selector = IndexSelector.NonGreedy(mapOf(-1 to null, -3 to null))
            selector.matches(3, 1) shouldBe true
            selector.matches(3, 2) shouldBe false
            selector.matches(3, 3) shouldBe true
        }


        "PostCondition" - {
            fun mockCmd() = cmd(
                "tellraw", "@a",
                """{"text":"Hello world","color":"red"}""",
                """{"text":"extra text"}""",
            )

            "Any matches everything" {
                PostCondition.Companion.Any.matches(mockCmd(), mockCmd().args[0]) shouldBe true
            }

            "MatchRegex checks arg content" {
                val cond = PostCondition.Companion.MatchRegex("""\{.*text.*}""")
                cond.matches(mockCmd(), mockCmd().args[1]) shouldBe true   // JSON arg
                cond.matches(mockCmd(), mockCmd().args[0]) shouldBe false  // "@a"
            }

            "Contain checks substring" {
                val cond = PostCondition.Companion.Contain("text")
                cond.matches(mockCmd(), mockCmd().args[1]) shouldBe true
                cond.matches(mockCmd(), mockCmd().args[0]) shouldBe false
            }

            "Equal checks exact match" {
                val cond = PostCondition.Companion.Equal("@a")
                cond.matches(mockCmd(), mockCmd().args[0]) shouldBe true
                cond.matches(mockCmd(), mockCmd().args[1]) shouldBe false
            }

            "At delegates to nested PostCondition at position" {
                val cond = PostCondition.Companion.At(2, PostCondition.Companion.MatchRegex("""\{.*text.*}"""))
                // At(2, regex) checks command[2] (1-based). In this cmd, command[2] = {"text":"Hello world","color":"red"}
                // which matches the regex. But the 2nd arg passed to matches() is irrelevant for At.
                cond.matches(mockCmd(), mockCmd().args[0]) shouldBe true  // At checks cmd[2], not the passed arg
            }

            "And requires all PostConditions" {
                val cond = PostCondition.Companion.And(
                    listOf(
                        PostCondition.Companion.Contain("text"),
                        PostCondition.Companion.MatchRegex("""\{.*}""")
                    )
                )
                cond.matches(mockCmd(), mockCmd().args[1]) shouldBe true   // contains "text" AND matches regex
                cond.matches(mockCmd(), mockCmd().args[0]) shouldBe false  // "@a"
            }

            "Or requires any PostCondition" {
                val cond = PostCondition.Companion.Or(
                    listOf(
                        PostCondition.Companion.Equal("@a"),
                        PostCondition.Companion.Contain("text"),
                    )
                )
                cond.matches(mockCmd(), mockCmd().args[0]) shouldBe true   // equal "@a"
                cond.matches(mockCmd(), mockCmd().args[1]) shouldBe true   // contains "text"
            }

            "None requires zero PostConditions match" {
                val cond = PostCondition.Companion.None(
                    listOf(
                        PostCondition.Companion.Contain("text"),
                        PostCondition.Companion.Equal("@a"),
                    )
                )
                cond.matches(mockCmd(), mockCmd().args[0]) shouldBe false  // equal "@a"
                cond.matches(mockCmd(), mockCmd().args[1]) shouldBe false  // contains "text"
            }
        }

        "ExtractPattern" - {
            "Greedy pattern with pre and post conditions" {
                val pattern = CommandExtractPattern(
                    command = "say",
                    preCondition = PreCondition.Companion.Any,
                    selector = IndexSelector.Greedy(0),
                    postCondition = PostCondition.Companion.Any,
                )
                pattern.command shouldBe "say"
                pattern.preCondition.matches(cmd("say", "hi")) shouldBe true
                // Greedy selector is handled via when-branch, not via .matches()
                when (pattern.selector) {
                    is IndexSelector.Greedy -> pattern.selector.position shouldBe 0
                    is IndexSelector.NonGreedy -> error("Expected Greedy")
                }
            }

            "NonGreedy Special + MatchRegex combination" {
                val pattern = CommandExtractPattern(
                    command = "tellraw",
                    preCondition = PreCondition.Companion.WithSize(2),
                    selector = IndexSelector.NonGreedy(mapOf(2 to null)),
                    postCondition = PostCondition.Companion.MatchRegex("""\{.*text.*}"""),
                )

                val validCmd = cmd(
                    "tellraw", "@a",
                    """{"text":"hello","color":"red"}"""
                )
                val extraArgsCmd = cmd("tellraw", "@a", "one", "two", "three")
                val wrongContentCmd = cmd("tellraw", "@a", "plain text")

                pattern.preCondition.matches(validCmd) shouldBe true
                pattern.preCondition.matches(extraArgsCmd) shouldBe true  // 4 args >= WithSize(2)

                val selector = pattern.selector as IndexSelector.NonGreedy
                selector.matches(2, 2) shouldBe true
                selector.matches(2, 1) shouldBe false

                pattern.postCondition.matches(validCmd, validCmd.args[1]) shouldBe true
                pattern.postCondition.matches(wrongContentCmd, wrongContentCmd.args[1]) shouldBe false
            }
        }

        "BuiltinCommandPatterns" - {
            "BuiltinSet" {
                listOf(
                    commandContentCase("say command", "say Hello world everyone", "Hello world everyone"),
                    // WithSize(2) is a lower bound, so a multi-token greedy message must still be extracted
                    commandContentCase("tell command multi-token message", "tell @a hello world", "hello world"),
                    commandContentCase("kick command optional reason", "kick @a reason here", "reason here"),
                    commandCase(
                        "tellraw command",
                        """tellraw @a {"text":"Hello","color":"red"}""",
                        """{"text":"Hello","color":"red"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "title command",
                        """title @a actionbar {"text":"Boss HP: 100"}""",
                        """{"text":"Boss HP: 100"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "bossbar add name",
                        """bossbar add test:bar {text:"Boss Bar"}""",
                        """{text:"Boss Bar"}""" withFormat FormatKind.SnbtStr,
                    ),
                    commandCase(
                        "bossbar set name",
                        """bossbar set mybar name {"text":"My Boss Bar"}""",
                        """{"text":"My Boss Bar"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "scoreboard objectives add",
                        """scoreboard objectives add myobj dummy {"text":"My Objective"}""",
                        """{"text":"My Objective"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "scoreboard objectives modify displayname",
                        """scoreboard objectives modify myobj displayname {text:"My Objective"}""",
                        """{text:"My Objective"}""" withFormat FormatKind.SnbtStr,
                    ),
                    commandCase(
                        "scoreboard objectives fixed numberformat",
                        """scoreboard objectives modify myobj numberformat fixed {"text":"Score"}""",
                        """{"text":"Score"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "scoreboard players display name",
                        """scoreboard players display name @s myobj {"text":"Player"}""",
                        """{"text":"Player"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "scoreboard players fixed numberformat",
                        """scoreboard players display numberformat @s myobj fixed {text:"Score"}""",
                        """{text:"Score"}""" withFormat FormatKind.SnbtStr,
                    ),
                    commandCase(
                        "team modify displayName",
                        """team modify myteam displayName {"text":"My Team"}""",
                        """{"text":"My Team"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "team modify prefix",
                        """team modify myteam prefix {"text":"[VIP]"}""",
                        """{"text":"[VIP]"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "team modify suffix",
                        """team modify myteam suffix {text:"!"}""",
                        """{text:"!"}""" withFormat FormatKind.SnbtStr,
                    ),
                    commandContentCase(
                        "blockdata",
                        """blockdata -80 50 -82 {"CustomName": "Never don't believe your inconvenient friend can help you"}""",
                        """"Never don't believe your inconvenient friend can help you""""
                    ),
                    commandContentCase(
                        "entitydata",
                        """blockdata -80 50 -82 {"CustomName": "They always delay what you want they to do"}""",
                        """"They always delay what you want they to do""""
                    ),
                    commandCase(
                        "data modify entity set value",
                        """data modify entity @s CustomName set value {"text":"Named Entity"}""",
                        """{"text":"Named Entity"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "data modify storage set value",
                        """data modify storage test:data label set value {text:"Stored Text"}""",
                        """{text:"Stored Text"}""" withFormat FormatKind.SnbtStr,
                    ),
                    commandCase(
                        "data modify block set value",
                        """data modify block ~ ~ ~ CustomName set value {"text":"Named Block"}""",
                        """{"text":"Named Block"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandContentCase(
                        "legacy fill",
                        "fill 0 0 0 0 0 0 grass{CustomName: 'And these messages should no any one especial the above who even not pay a little attention to me can see'} destroy",
                        "'And these messages should no any one especial the above who even not pay a little attention to me can see'"
                    ),
                    commandContentCase(
                        "give (old)",
                        """give @p stick{display:{Name:"text"}}""",
                        "\"text\""
                    ),
                    commandContentCase(
                        "give (new)",
                        """give @s wooden_sword[custom_name={"color":"yellow","italic":false,"text":"盗火匕首"},unbreakable={},attribute_modifiers=[{id:"base_attack_damage",type:"attack_damage",amount:2,operation:"add_value",slot:"mainhand"},{id:"base_attack_speed",type:"attack_speed",amount:-2.4,operation:"add_value",slot:"mainhand"}],tooltip_display={hidden_components:["unbreakable"]},custom_data={true_price:4}]""",
                        """{"color":"yellow","italic":false,"text":"盗火匕首"}"""
                    ),
                    // ---- legacy forms where the NBT is a trailing argument (until 1.13) ----
                    commandContentCase(
                        "give legacy dataTag",
                        // https://minecraft.wiki/w/Commands/give?oldid=1167849
                        // give <player> <item> [amount] [data] [dataTag]
                        """give @p minecraft:skull 1 3 {display:{Name:"Skull name"}}""",
                        "\"Skull name\""
                    ),
                    commandContentCase(
                        "fill legacy dataValue + oldBlockHandling + dataTag",
                        // https://minecraft.wiki/w/Commands/fill?oldid=1173481
                        // fill <x1> <y1> <z1> <x2> <y2> <z2> <block> [dataValue|state] [oldBlockHandling] [dataTag]
                        """fill 0 0 0 2 2 2 minecraft:chest 0 replace {Items:[{id:"book",tag:{display:{Name:"Filled chest"}}}]}""",
                        "\"Filled chest\""
                    ),
                    commandContentCase(
                        "replaceitem entity legacy(before 1.13) dataTag",
                        """replaceitem entity @s slot.armor.head minecraft:skull 1 3 {display:{Name:"Head name"}}""",
                        "\"Head name\""
                    ),
                    commandContentCase(
                        "replaceitem block legacy(before 1.13) dataTag",
                        """replaceitem block ~ ~1 ~ slot.container.0 minecraft:paper 1 0 {display:{Name:"Chest item"}}""",
                        "\"Chest item\""
                    ),
                    commandContentCase(
                        "replaceitem entity legacy[1.13, 1.17) item stack",
                        """replaceitem entity @p[tag=abc,nbt={SelectedItem:{id:"minecraft:sea_pickle",Count:2b}}] weapon.mainhand sea_pickle{display:{Name:"\"SomeText\""}} 1""",
                        """"\"SomeText\"""""
                    ),
                    commandContentCase(
                        "replaceitem block legacy[1.13, 1.17) item stack",
                        """replaceitem block -1 170 -96 container.4 book{HerobrineBook:1b,display:{Lore:['{"text":"ABC","italic":"true","color":"dark_red"}']}}""",
                        """['{"text":"ABC","italic":"true","color":"dark_red"}']"""
                    ),
                    commandContentCase(
                        "scoreboard players tag legacy dataTag",
                        // https://minecraft.wiki/w/Scoreboard?oldid=1184804
                        // scoreboard players tag <entity> add|remove <tagName> [dataTag]
                        """scoreboard players tag @e[type=item] add card {Item:{tag:{display:{Name:"Tagged item"}}},OnGround:1b}""",
                        "\"Tagged item\""
                    ),
                    commandContentCase(
                        "scoreboard players set legacy dataTag",
                        // https://minecraft.wiki/w/Scoreboard?oldid=1184804
                        // scoreboard players set|add|remove <entity> <objective> <score> [dataTag]
                        """scoreboard players set @a collectors 1 {Inventory:[{Slot:0b,tag:{display:{Name:"Filter item"}}}]}""",
                        "\"Filter item\""
                    ),
                    commandContentCase(
                        "summon",
                        """summon block_display -106 3 -436 {NoGravity:1b,Glowing:1b,CustomNameVisible:0b,Tags:["wickedorb"],CustomName:{"bold":true,"color":"dark_purple","text":"彩叶"},glow_color_override:0,transformation:{left_rotation:[0f,0f,0f,1f],right_rotation:[0f,0f,0f,1f],translation:[0f,0f,0f],scale:[3f,3f,3f]},block_state:{Name:"minecraft:crying_obsidian"}}""",
                        """{"bold":true,"color":"dark_purple","text":"彩叶"}"""
                    ),
                    commandContentCase(
                        "item modify entity inline component",
                        """item modify entity @p weapon.mainhand {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Modify entity"}}}""",
                        """{text:"Modify entity"}""",
                    ),
                    commandContentCase(
                        "item modify block inline component",
                        """item modify block ~ ~ ~ container.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Modify block"}}}""",
                        """{text:"Modify block"}""",
                    ),
                    commandContentCase(
                        "item modify inline name",
                        """item modify entity @p weapon.mainhand {function:"minecraft:set_name",name:"Modifier name"}""",
                        "\"Modifier name\"",
                    ),
                    commandContentCase(
                        "item replace entity with item component",
                        """item replace entity @s weapon.mainhand with minecraft:paper[custom_name={text:"Replace entity"}]""",
                        """{text:"Replace entity"}""",
                    ),
                    commandContentCase(
                        "item replace block with item component",
                        """item replace block ~ ~ ~ container.0 with minecraft:paper[custom_name={text:"Replace block"}]""",
                        """{text:"Replace block"}""",
                    ),
                    commandContentCase(
                        "item fill entity with item component",
                        """item fill entity @s container.* with minecraft:paper[custom_name={text:"Fill entity"}]""",
                        """{text:"Fill entity"}""",
                    ),
                    commandContentCase(
                        "item fill block with item component",
                        """item fill block ~ ~ ~ container.* with minecraft:paper[custom_name={text:"Fill block"}]""",
                        """{text:"Fill block"}""",
                    ),
                    commandContentCase(
                        "item override entity with item component",
                        """item override entity @s container.* with minecraft:paper[custom_name={text:"Override entity"}]""",
                        """{text:"Override entity"}""",
                    ),
                    commandContentCase(
                        "item override block with item component",
                        """item override block ~ ~ ~ container.* with minecraft:paper[custom_name={text:"Override block"}]""",
                        """{text:"Override block"}""",
                    ),
                    commandContentCase(
                        "item replace entity from entity modifier",
                        """item replace entity @s weapon.mainhand from entity @p hotbar.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Replace entity entity"}}}""",
                        """{text:"Replace entity entity"}""",
                    ),
                    commandContentCase(
                        "item replace entity from block modifier",
                        """item replace entity @s weapon.mainhand from block ~ ~ ~ container.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Replace entity block"}}}""",
                        """{text:"Replace entity block"}""",
                    ),
                    commandContentCase(
                        "item replace block from entity modifier",
                        """item replace block ~ ~ ~ container.0 from entity @s hotbar.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Replace block entity"}}}""",
                        """{text:"Replace block entity"}""",
                    ),
                    commandContentCase(
                        "item replace block from block modifier",
                        """item replace block ~ ~ ~ container.0 from block ~ ~ ~ container.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Replace block block"}}}""",
                        """{text:"Replace block block"}""",
                    ),
                    commandContentCase(
                        "item fill entity from entity modifier",
                        """item fill entity @s container.* from entity @p hotbar.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Fill entity entity"}}}""",
                        """{text:"Fill entity entity"}""",
                    ),
                    commandContentCase(
                        "item fill entity from block modifier",
                        """item fill entity @s container.* from block ~ ~ ~ container.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Fill entity block"}}}""",
                        """{text:"Fill entity block"}""",
                    ),
                    commandContentCase(
                        "item fill block from entity modifier",
                        """item fill block ~ ~ ~ container.* from entity @s hotbar.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Fill block entity"}}}""",
                        """{text:"Fill block entity"}""",
                    ),
                    commandContentCase(
                        "item fill block from block modifier",
                        """item fill block ~ ~ ~ container.* from block ~ ~ ~ container.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Fill block block"}}}""",
                        """{text:"Fill block block"}""",
                    ),
                    commandContentCase(
                        "item override entity from entity modifier",
                        """item override entity @s container.* from entity @p hotbar.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Override entity entity"}}}""",
                        """{text:"Override entity entity"}""",
                    ),
                    commandContentCase(
                        "item override entity from block modifier",
                        """item override entity @s container.* from block ~ ~ ~ container.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Override entity block"}}}""",
                        """{text:"Override entity block"}""",
                    ),
                    commandContentCase(
                        "item override block from entity modifier",
                        """item override block ~ ~ ~ container.* from entity @s hotbar.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Override block entity"}}}""",
                        """{text:"Override block entity"}""",
                    ),
                    commandContentCase(
                        "item override block from block modifier",
                        """item override block ~ ~ ~ container.* from block ~ ~ ~ container.0 {function:"minecraft:set_components",components:{"minecraft:item_name":{text:"Override block block"}}}""",
                        """{text:"Override block block"}""",
                    ),
                    commandCase(
                        "replaceitem block components",
                        """replaceitem block ~ ~ ~ slot.container 0 minecraft:paper 1 0 {"minecraft:keep_on_death":{}}""",
                        """{"minecraft:keep_on_death":{}}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "replaceitem block old handling components",
                        """replaceitem block ~ ~ ~ slot.container 0 destroy minecraft:paper 1 0 {"minecraft:keep_on_death":{}}""",
                        """{"minecraft:keep_on_death":{}}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "replaceitem entity components",
                        """replaceitem entity @s slot.weapon.mainhand 0 minecraft:paper 1 0 {"minecraft:keep_on_death":{}}""",
                        """{"minecraft:keep_on_death":{}}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "replaceitem entity old handling components",
                        """replaceitem entity @s slot.weapon.mainhand 0 destroy minecraft:paper 1 0 {"minecraft:keep_on_death":{}}""",
                        """{"minecraft:keep_on_death":{}}""" withFormat FormatKind.JsonStr,
                    ),
                    commandCase(
                        "team add displayName",
                        """team add myteam {"text":"My Team"}""",
                        """{"text":"My Team"}""" withFormat FormatKind.JsonStr,
                    ),
                    commandContentCase(
                        "setblock with NBT data (legacy)",
                        """setblock ~ ~1 ~ chest 0 replace {Items:[{id:"book",tag:{display:{Name:"§c§lMETA_REPLACE"}}}]}""",
                        """"§c§lMETA_REPLACE""""
                    ),
                    commandContentCase(
                        "setblock with NBT data (old)",
                        """setblock ~ ~ ~ minecraft:chest {CustomName:'{"text":"Treasure","color":"gold"}'}""",
                        """'{"text":"Treasure","color":"gold"}'"""
                    ),
                    commandContentCase(
                        "setblock with NBT data (new)",
                        """setblock -244 88 610 minecraft:spruce_wall_sign[facing=north]{Text1:'"A"'}""",
                        """'"A"'"""
                    ),
                    commandContentCase(
                        "data merge entity NBT",
                        """data merge entity @s {CustomName:'{"text":"Named Entity"}'}""",
                    ),
                    commandContentCase(
                        "data merge block NBT",
                        """data merge block ~ ~ ~ {CustomName:'{"text":"Block Name"}'}""",
                    ),
                ).test()
            }
        }
    }

    "TargetSelector" - {
        fun extractTargetSelector(mcf: String): List<StringIndicesWithSyntaxFormat> {
            val cmds = parseMCFunction(mcf)
            return cmds.flatMap { CommandExtractorIntrinsic.extractFromTargetSelector(it.args) }
        }

        "should be target selector" {
            listOf(
                "@a[name=abc]",
                "@p[name=abc]",
                "@n[name=abc]",
                "@r[name=abc]",
                "@s[name=abc]",
                "@n[name=abc]",
            ).all {
                it.isTargetSelector() && it.getTargetSelectorName()?.content == "abc"
            }.shouldBeTrue()
        }

        "extracts literal name" {
            val slices = extractTargetSelector("say @p[name=foo]")
            slices.size shouldBe 1
            slices[0].content shouldBe "foo"
            slices[0].syntax shouldBe SnbtSyntaxKind.LiteralString
        }

        "extracts name with colon (namespaced)" {
            val slices = extractTargetSelector("say @p[name=foo:bar]")
            slices.size shouldBe 1
            slices[0].content shouldBe "foo:bar"
            slices[0].syntax shouldBe SnbtSyntaxKind.LiteralString
        }

        "extracts double-quoted name with quotes preserved in content" {
            // content stores the raw value including surrounding quotes
            val slices = extractTargetSelector("""say @p[name="hello"]""")
            slices.size shouldBe 1
            slices[0].content shouldBe "\"hello\""
            slices[0].syntax shouldBe SnbtSyntaxKind.DoubleQuoteString
        }

        "extracts single-quoted name with quotes preserved in content" {
            val slices = extractTargetSelector("say @p[name='hello']")
            slices.size shouldBe 1
            slices[0].content shouldBe "'hello'"
            slices[0].syntax shouldBe SnbtSyntaxKind.SingleQuoteString
        }

        "extracts negative name" {
            val slices = extractTargetSelector("say @p[name=!foo]")
            slices.size shouldBe 1
            slices[0].content shouldBe "foo"
            slices[0].syntax shouldBe SnbtSyntaxKind.LiteralString
        }

        "extracts name when selector has multiple properties" {
            val slices = extractTargetSelector("""say @p[type=minecraft:player,name="foo",tag=bar]""")
            slices.size shouldBe 1
            slices[0].content shouldBe "\"foo\""
            slices[0].syntax shouldBe SnbtSyntaxKind.DoubleQuoteString
        }

        "extracts name from last property before closing bracket" {
            val slices = extractTargetSelector("say @e[tag=carried,name=Foo]")
            slices.size shouldBe 1
            slices[0].content shouldBe "Foo"
            slices[0].syntax shouldBe SnbtSyntaxKind.LiteralString
        }

        "does not extract when no name argument" {
            val slices = extractTargetSelector("say @p")
            slices.size shouldBe 0
        }

        "does not extract from non-selector args" {
            val slices = extractTargetSelector("say hello world")
            slices.size shouldBe 0
        }

        "extracts from multiple selectors in one command" {
            val slices = extractTargetSelector("""say @p[name="foo"] @s[name=bar]""")
            slices.size shouldBe 2
            slices[0].content shouldBe "\"foo\""
            slices[0].syntax shouldBe SnbtSyntaxKind.DoubleQuoteString
            slices[1].content shouldBe "bar"
            slices[1].syntax shouldBe SnbtSyntaxKind.LiteralString
        }

        "indices slice back to the exact name value in the original string" {
            // For literal name, indices cover just the value (without trailing bracket)
            val raw = "say @p[name=foo]"
            val slices = extractTargetSelector(raw)
            slices.size shouldBe 1
            val slice = slices[0]
            slice.content shouldBe "foo"
            raw.substring(slice.indices) shouldBe "foo"
        }

        "indices for double-quoted name include the quotes" {
            // For double-quoted name, indices cover the quoted value (without trailing bracket)
            val raw = "say @p[name=\"foo\"]"
            val slices = extractTargetSelector(raw)
            slices.size shouldBe 1
            val slice = slices[0]
            slice.content shouldBe "\"foo\""
            raw.substring(slice.indices) shouldBe "\"foo\""
        }

        "indices for single-quoted name include the quotes" {
            val raw = "say @p[name='foo']"
            val slices = extractTargetSelector(raw)
            slices.size shouldBe 1
            val slice = slices[0]
            slice.content shouldBe "'foo'"
            raw.substring(slice.indices) shouldBe "'foo'"
        }
    }

    "RecursiveSubcommand" - {
        fun shouldMatches(mcf: String, vararg expectedContents: String) {
            val cmds = parseMCFunction(mcf)
            val matches = cmds.flatMap {
                shouldNotRaise {
                    context(Logger.Console()) {
                        extractTextFromCommand(it)
                    }
                }
            }
            matches.isNotEmpty() shouldBe true
            if (expectedContents.isNotEmpty()) {
                matches.map { it.content } shouldBe expectedContents.toList()
            }
        }

        "legacy execute" { // before 1.12.2 (inclusive)
            shouldMatches("execute @p ~ ~ ~ say Hello world", "Hello world")
            shouldMatches("execute @p ~ ~ ~ /say Hello world", "Hello world")
        }

        "execute as @p run say" {
            shouldMatches("execute as @p run say Hello world", "Hello world")
        }

        "execute at @e run say" {
            shouldMatches("execute at @e run say Hello world", "Hello world")
        }

        "return run say" {
            shouldMatches("return run say Hello world", "Hello world")
        }

        "execute as @p run tellraw" {
            shouldMatches(
                """execute as @p run tellraw @a {"text":"Hello","color":"red"}""",
                """{"text":"Hello","color":"red"}"""
            )
        }

        "execute ... run execute ... run nested deep" {
            shouldMatches(
                "execute as @p run execute at @e run say deep hello",
                "deep hello"
            )
        }

        "execute run say with greedy extraction gets full remainder" {
            shouldMatches(
                "execute as @p run say hello world foo bar",
                "hello world foo bar"
            )
        }
    }

    "GreedyRange" - {
        fun shouldMatches(mcf: String, vararg expectedContents: String) {
            val cmds = parseMCFunction(mcf)
            val matches = cmds.flatMap {
                shouldNotRaise {
                    context(Logger.Console()) {
                        extractTextFromCommand(it)
                    }
                }
            }
            matches.isNotEmpty() shouldBe true
            if (expectedContents.isNotEmpty()) {
                matches.map { it.content } shouldBe expectedContents.toList()
            }
        }

        "greedy from position 0 extracts all text after command name" {
            shouldMatches("say hello world", "hello world")
        }

        "greedy from position 0 with no args uses full name offset" {
            // command.name.length == command.raw.length: a bare command with no args at all.
            // The greedy range then falls back to the name offset and collapses to an empty
            // slice, so the command name is never offered for translation.
            val cmds = parseMCFunction("say")
            cmds.size shouldBe 1

            val matches = cmds.flatMap(::matchCmd)

            matches.size shouldBe 1
            val slice = matches.single()
            slice.content shouldBe ""
            slice.indices.first shouldBe "say".length // the name offset, not 0
        }

        "greedy from position 0 with single word arg" {
            shouldMatches("say hello", "hello")
        }
    }
})
