/* YumaPlayer | GPL-3.0 */
package re.muwmix.yuma.innertube.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import re.muwmix.yuma.innertube.models.Run
import java.io.IOException

class YouTubeLyricsTest {
    private fun response(rows: String) = Json.parseToJsonElement(
        """{"contents":[{"timedLyricsData":[$rows]}]}""",
    ).jsonObject

    @Test
    fun usesTimedLinesWithoutCallingWeb() = runBlocking {
        val rows = """
            {"lyricLine":" 第一行 ","cueRange":{"startTimeMilliseconds":0}},
            {"lyricLine":"A\nB","cueRange":{"startTimeMilliseconds":"62003"}}
        """
        assertEquals("[00:00.000]第一行\n[01:02.003]A B", loadYouTubeLyrics({ response(rows) }, { error("unexpected") }))
    }

    @Test
    fun incompleteOrInvalidTimestampsPreserveAllText() {
        for (time in listOf("null", "-1", "\"bad\"", "0")) {
            val rows = """
                {"lyricLine":"A","cueRange":{"startTimeMilliseconds":0}},
                {"lyricLine":"B","cueRange":{"startTimeMilliseconds":$time}}
            """
            assertEquals("A\nB", parseTimedLyrics(response(rows)))
        }
        assertEquals("A\nB", parseTimedLyrics(response("""{"lyricLine":"A"},{"lyricLine":"B","cueRange":{"startTimeMilliseconds":5}}""")))
    }

    @Test
    fun emptyOrFailedTimedLookupUsesAllWebRuns() = runBlocking {
        val web = listOf(Run("one\n", null), Run("two", null))
        assertEquals("one\ntwo", loadYouTubeLyrics({ throw IOException() }, { web }))
        assertEquals("one\ntwo", loadYouTubeLyrics({ response("""null,{"lyricLine":" "},{"lyricLine":3}""") }, { web }))
        assertNull(loadYouTubeLyrics({ response("") }, { emptyList() }))
    }

    @Test(timeout = 6000)
    fun stalledTimedRequestLeavesTimeForWeb() = runBlocking {
        assertEquals("web", loadYouTubeLyrics({ awaitCancellation() }, { listOf(Run("web", null)) }))
    }

    @Test(expected = CancellationException::class)
    fun cancellationDoesNotStartWebRequest() {
        runBlocking { loadYouTubeLyrics({ throw CancellationException() }, { error("unexpected") }) }
    }
}
