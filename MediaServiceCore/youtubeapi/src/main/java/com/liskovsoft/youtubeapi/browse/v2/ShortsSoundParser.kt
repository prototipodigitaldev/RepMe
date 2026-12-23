package com.liskovsoft.youtubeapi.browse.v2

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.liskovsoft.mediaserviceinterfaces.data.MediaItem
import com.liskovsoft.mediaserviceinterfaces.data.ShortsSound
import com.liskovsoft.youtubeapi.common.models.gen.ShortsItem
import com.liskovsoft.youtubeapi.common.models.gen.getVideoId
import com.liskovsoft.youtubeapi.common.models.impl.mediaitem.SoundShortsMediaItem

private const val AUDIO_PANEL_TAG = "engagement-panel-shorts-audio-pivot"

internal data class ShortsSoundImpl(
    private val icon: String?, private val cover: String?, private val title: String?,
    private val channel: String?, private val token: String
): ShortsSound {
    override fun getIconUrl() = icon
    override fun getCoverUrl() = cover
    override fun getName() = title
    override fun getAuthor() = channel
    override fun getVideosToken() = token
}

// Igual que en ReelCountsParser: se busca por nombre de clave y no por ruta, que el servidor cambia a menudo
private fun findAll(node: JsonElement, key: String, result: MutableList<JsonElement> = mutableListOf()): List<JsonElement> {
    if (node.isJsonArray) {
        node.asJsonArray.forEach { findAll(it, key, result) }
    } else if (node.isJsonObject) {
        node.asJsonObject.entrySet().forEach {
            if (it.key == key) result.add(it.value) else findAll(it.value, key, result)
        }
    }
    return result
}

private fun JsonElement.find(key: String): JsonElement? = findAll(this, key).firstOrNull()

private fun JsonElement.text(): String? = takeIf { it.isJsonPrimitive }?.asString

private fun JsonElement.sourceUrls(): List<String> =
    find("sources")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.find("url")?.text() } ?: emptyList()

/** null = el Short no trae sonido (o cambió el formato): sin miniatura. */
internal fun parseShortsSound(root: JsonElement): ShortsSound? {
    val panel = findAll(root, "engagementPanelSectionListRenderer")
        .firstOrNull { it.find("identifier")?.find("tag")?.text() == AUDIO_PANEL_TAG } ?: return null
    val token = panel.find("continuationCommand")?.find("token")?.text() ?: return null
    val header = panel.find("pageHeaderViewModel")

    return ShortsSoundImpl(
        root.find("pivotButtonViewModel")?.sourceUrls()?.lastOrNull(),
        header?.find("contentPreviewImageViewModel")?.sourceUrls()?.firstOrNull(),
        header?.find("dynamicTextViewModel")?.find("content")?.text(),
        header?.find("avatarStackViewModel")?.find("text")?.find("content")?.text(),
        token
    )
}

/** Shorts de un sonido, sin repetidos (la app los usa como cola) y en el orden del servidor. */
internal fun parseShortsSoundVideos(root: JsonElement): List<MediaItem>? {
    val gson = Gson()

    return findAll(root, "shortsLockupViewModel").mapNotNull { node ->
        val obj: JsonObject = node.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val videoId = gson.fromJson(obj, ShortsItem::class.java).getVideoId() ?: return@mapNotNull null
        val metadata = obj.get("overlayMetadata")
        // Aquí las tarjetas no traen título aparte: va en el texto de accesibilidad, antes de las vistas
        val title = metadata?.find("primaryText")?.find("content")?.text()
            ?: obj.get("accessibilityText")?.text()?.substringBeforeLast(", ")
        val views = (metadata?.find("secondRow") ?: metadata?.find("secondaryText"))?.find("content")?.text()

        videoId to SoundShortsMediaItem(videoId, title, views, obj.get("thumbnailViewModel")?.sourceUrls()?.firstOrNull())
    }.distinctBy { it.first }.map { it.second }.takeIf { it.isNotEmpty() }
}
