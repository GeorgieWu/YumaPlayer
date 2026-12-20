/*
 * YumaPlayer | Adapted from ArchiveTune core by Rukamori (GPL-3.0)
 * https://github.com/rukamori/core/tree/c331f66f3cfb7b1dfcf77599eb284a9a4974c55a
 */
package re.muwmix.yuma.innertube.playback

import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import re.muwmix.yuma.innertube.models.Run

// Leave room in the provider's overall deadline for WEB_REMIX.
internal suspend fun loadYouTubeLyrics(
    timed: suspend () -> JsonObject,
    web: suspend () -> List<Run>?,
): String? {
    val lyrics = try {
        withTimeoutOrNull(2_500L) { parseTimedLyrics(timed()) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    return lyrics ?: web()?.joinToString("") { it.text }?.takeIf { it.isNotBlank() }
}

private data class Line(val text: String, val startMs: Long?)

internal fun parseTimedLyrics(element: JsonElement, depth: Int = 0): String? {
    if (depth > 32) return null
    return when (element) {
        is JsonObject -> (element["timedLyricsData"] as? JsonArray)?.renderLines()
            ?: element.values.firstNotNullOfOrNull { parseTimedLyrics(it, depth + 1) }
        is JsonArray -> element.firstNotNullOfOrNull { parseTimedLyrics(it, depth + 1) }
        else -> null
    }
}

private fun JsonArray.renderLines(): String? {
    val lines = mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val lyric = row["lyricLine"] as? JsonPrimitive ?: return@mapNotNull null
        if (!lyric.isString) return@mapNotNull null
        val text = lyric.content.replace('\r', ' ').replace('\n', ' ').trim()
        if (text.isEmpty()) return@mapNotNull null
        val range = row["cueRange"] as? JsonObject
        val ms = (range?.get("startTimeMilliseconds") as? JsonPrimitive)?.longOrNull
        Line(text, ms?.takeIf { it >= 0 })
    }
    if (lines.isEmpty()) return null
    // The app treats the whole result as LRC once it sees a timestamp. Keep every line.
    if (lines.any { it.startMs == null } || lines.none { it.startMs != 0L }) {
        return lines.joinToString("\n") { it.text }
    }
    return lines.joinToString("\n") { line ->
        val ms = requireNotNull(line.startMs)
        "[%02d:%02d.%03d]".format(Locale.ROOT, ms / 60_000, ms / 1000 % 60, ms % 1000) + line.text
    }
}
