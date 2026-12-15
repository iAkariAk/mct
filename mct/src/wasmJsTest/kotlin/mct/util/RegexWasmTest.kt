package mct.util

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class RegexWasmTest : FunSpec({
    test("leading inline flags are hoisted into JS flags") {
        ("(?s)^-- MCT:TRANSLATED --\n(.*?)\n-- MCT:TERMS --\n(.*?)(?:\n-- MCT:END --)?\\s*$").toRegex2()
            .matchEntire("-- MCT:TRANSLATED --\n[0] hi\n-- MCT:TERMS --\n{}")
            ?.groupValues?.get(1) shouldBe "[0] hi"
        ("(?i)abc").toRegex2().containsMatchIn("xxABCxx") shouldBe true
    }
})
