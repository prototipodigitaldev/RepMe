package com.liskovsoft.youtubeapi.browse.v2

import com.google.gson.JsonElement
import com.liskovsoft.mediaserviceinterfaces.data.ReelCounts

internal data class ReelCountsImpl(private val comments: String?, private val saves: String?): ReelCounts {
    override fun getCommentCount() = comments
    override fun getSaveCount() = saves
}

/**
 * Los botones van muy anidados en claves que el servidor cambia a menudo, así que se recorre el árbol y se
 * reconocen por el nombre del icono, no por la ruta ni por la posición.
 */
internal fun parseReelCounts(root: JsonElement): ReelCounts? {
    var comments: String? = null
    var saves: String? = null

    fun walk(node: JsonElement) {
        if (comments != null && saves != null) return

        if (node.isJsonArray) {
            node.asJsonArray.forEach { walk(it) }
        } else if (node.isJsonObject) {
            val obj = node.asJsonObject
            val icon = obj.get("iconName")?.takeIf { it.isJsonPrimitive }?.asString
            // Sin cifras es el rótulo del botón («Guardar»), no un contador
            val title = obj.get("title")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { text -> text.any { it.isDigit() } }
            if (icon != null && title != null) {
                if (comments == null && icon.contains("comment", true)) comments = title
                else if (saves == null && icon.contains("bookmark", true)) saves = title
            }
            obj.entrySet().forEach { walk(it.value) }
        }
    }

    walk(root)

    return if (comments != null || saves != null) ReelCountsImpl(comments, saves) else null
}
