package re.muwmix.yuma.spotify

import re.muwmix.yuma.models.MediaMetadata
import re.muwmix.yuma.models.toSong
import re.muwmix.yuma.spotify.matching.SpotifySearchScorer
import re.muwmix.yuma.spotify.matching.TrackMatcher
import re.muwmix.yuma.spotify.matching.TrackQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpacedArtistNameTest {
    @Test
    fun letterSpacedNamesAreCollapsed() {
        assertEquals("Gateway ゲートウェイ", collapseSpacedLetters("G a t e w a y ゲートウェイ"))
        assertEquals("telepath テレパシー能力者", collapseSpacedLetters("t e l e p a t h テレパシー能力者"))
        assertEquals("Frank Ocean", collapseSpacedLetters("Frank Ocean"))
        assertEquals("A B", collapseSpacedLetters("A B"))
    }

    private data class Candidate(val title: String, val artists: List<String>, val durationMs: Long)

    @Test
    fun mixedScriptArtistDoesNotMatchAnotherArtistsSameTitle() {
        // Regression: Gateway's "忘れない" was matched to "忘れない" by Release
        // because any name containing Japanese counted as a script mismatch.
        val scorer = SpotifySearchScorer(TrackMatcher())
        val track =
            TrackQuery(
                artist = collapseSpacedLetters("G a t e w a y ゲートウェイ"),
                title = "忘れない",
                durationMs = 200_000,
            )
        val wrong = Candidate("忘れない", listOf("Release"), 201_000)
        val strict =
            scorer.pickGeneric(track, listOf(wrong), { it.title }, { it.artists }, { it.durationMs })
        val fallback =
            scorer.pickByTokenOverlap(track, listOf(wrong), { it.title }, { it.artists }, { it.durationMs })
        assertEquals(null, strict.accepted)
        assertEquals(null, fallback?.accepted)
    }

    private fun track(artist: String, seconds: Int = 200) =
        MediaMetadata(artist, "veil", listOf(MediaMetadata.Artist(artist, artist)), seconds)

    @Test
    fun japaneseOnlyArtistStillMatchesItsRomanisedName() {
        val local = track("Keina Suda", 202).toSong()
        assertEquals(local, SpotifyPlaceholders.selectLocalSong(track("須田景凪"), listOf(local)))
    }

    @Test
    fun crossScriptLocalMatchRequiresSameTitleAndKnownDurationWithinTwoSeconds() {
        val source = track("須田景凪")
        val candidate = track("Keina Suda")
        for (other in listOf(candidate.copy(title = "Different"), candidate.copy(duration = -1), candidate.copy(duration = 203))) {
            assertNull(SpotifyPlaceholders.selectLocalSong(source, listOf(other.toSong())))
        }
        assertNull(SpotifyPlaceholders.selectLocalSong(source.copy(duration = 0), listOf(candidate.toSong())))
    }

    @Test
    fun localMatchPrefersDirectCreditAndRejectsAmbiguousTransliterations() {
        val source = track("須田景凪")
        val candidates = listOf(track("Keina Suda").toSong(), track("Another Singer").toSong())
        assertNull(SpotifyPlaceholders.selectLocalSong(source, candidates))
        val direct = source.toSong()
        assertEquals(direct, SpotifyPlaceholders.selectLocalSong(source, candidates + direct))
    }

    @Test
    fun collapsedNameCountsAsArtistEvidence() {
        val scorer = SpotifySearchScorer(TrackMatcher())
        assertTrue(
            scorer.hasArtistEvidence(
                trackArtists = listOf(collapseSpacedLetters("G a t e w a y ゲートウェイ")),
                candidateTitle = "恋人の動き",
                candidateArtists = listOf("Gateway"),
            ),
        )
    }
}
