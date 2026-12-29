package io.github.cornpiess.hushtype.audio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilenceTest {
    @Test
    fun detectsQuietAudio() {
        assertTrue(isSilent(ShortArray(16_000) { 20 }))
        assertTrue(isSilent(ShortArray(0)))
    }

    @Test
    fun keepsAudioWithAnyLoudPart() {
        assertFalse(isSilent(ShortArray(16_000) { if (it in 8000 until 9600) 1500 else 0 }))
    }
}
