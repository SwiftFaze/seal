package dev.seal.domain

import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MatchingTest {
    private val names =
        listOf("AB12", "AB12X", "44", "8", "mix", "Q9+", "Night Bus")
            .mapIndexed { index, name -> TrackName(index + 1L, name) }

    @ParameterizedTest
    @CsvSource(
        "AB12.wav, 1",
        "ab12.WAV, 1",
        "AB123.wav, 1",
        "AB12-fixed-rewind.wav, 1",
        "AB12 (2).wav, 1",
        "AB12X.wav, 2",
        "443.wav, 3",
        "8.wav, 4",
        "8 v2.wav, 4",
        "Q9+.wav, 6",
        "restart - AB12.wav, 1",
        "night bus master.wav, 7",
    )
    fun `recognises a track in a file name`(
        file: String,
        track: Long,
    ) = assertEquals(track, Matching.trackOf(file, names))

    @ParameterizedTest
    @CsvSource("8455.wav", "81.wav", "4455.wav", "remix.wav", "evening mix.wav", "xAB12.wav", "take3.wav")
    fun `leaves unclear names to a person`(file: String) = assertNull(Matching.trackOf(file, names))

    @Test
    fun `two tracks with the same name are unclear`() {
        assertNull(Matching.trackOf("AB12.wav", names + TrackName(99, "AB12")))
    }

    @Test
    fun `one track known by the same name twice is clear`() {
        assertEquals(1, Matching.trackOf("AB12.wav", names + TrackName(1, "AB12")))
    }
}
