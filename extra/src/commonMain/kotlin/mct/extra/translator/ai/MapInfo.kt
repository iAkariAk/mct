package mct.extra.translator.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("mct_info")
data class MapInfo(
    val name: String? = null,
    val source: String? = null,
    val version: String? = null,
    @SerialName("minecraft_version")
    val minecraftVersion: String? = null,
    val description: String? = null,
    val authors: List<String> = emptyList()
) {
    companion object {
        val None = MapInfo()
    }
}
