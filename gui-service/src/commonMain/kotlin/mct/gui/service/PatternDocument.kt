package mct.gui.service

import kotlinx.serialization.json.*
import mct.cext.CextPattern
import mct.serializer.MCTJson

private val pretty = Json(MCTJson) { prettyPrint = true }

class PatternDocument(slot: PatternSlot, source: String?) {
    private val root = source?.let(MCTJson::parseToJsonElement)
    private val metadata = if (slot == PatternSlot.Cext) root?.jsonObject ?: JsonObject(emptyMap()) else null
    val rules = if (metadata == null) root?.jsonArray.orEmpty() else metadata["customs"]?.jsonArray.orEmpty()
    val presets = metadata?.get("opt_in")?.jsonArray.orEmpty()

    fun encode(rows: List<JsonElement>, selected: List<JsonElement> = presets): String {
        val result = if (metadata == null) JsonArray(rows) else {
            val fields = metadata.toMutableMap()
            fields["customs"] = JsonArray(rows)
            if (selected.isNotEmpty() || "opt_in" in fields) fields["opt_in"] = JsonArray(selected)
            JsonObject(fields).also { MCTJson.decodeFromJsonElement<CextPattern>(it) }
        }
        return pretty.encodeToString<JsonElement>(result)
    }
}
