package com.example.boxingtimer.session

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

class SoundResourcesTest {
    private fun wave(clip: SoundClip): ByteArray =
        File(System.getProperty("boxing.project"), "app/src/main/res/raw/${clip.fileName}.wav").readBytes()

    @ParameterizedTest @EnumSource(value = SoundClip::class, names = ["WARNING", "COUNTDOWN", "PREPARATION", "ROUND", "REST", "FINISH"])
    fun `original clip is audible PCM with bounded amplitude and expected duration`(clip: SoundClip) {
        val bytes = wave(clip)
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        assertEquals(1, data.getShort(20).toInt())
        assertEquals(1, data.getShort(22).toInt())
        assertEquals(22_050, data.getInt(24))
        assertEquals(16, data.getShort(34).toInt())
        assertEquals(bytes.size - 44, data.getInt(40))
        assertTrue(abs((bytes.size - 44) / 44.1 - clip.durationMillis) < 1)
        val peak = (44 until bytes.size step 2).maxOf { abs(data.getShort(it).toInt()) }
        assertTrue(peak in 1_000..25_000, "Audio vacío o saturado: $clip, pico $peak")
    }

    @Test fun `triple warning has three audible pulses separated by silence`() {
        val data = ByteBuffer.wrap(wave(SoundClip.WARNING)).order(ByteOrder.LITTLE_ENDIAN)
        fun peak(fromMs: Int, toMs: Int): Int {
            val from = (fromMs * 22.05).roundToInt()
            val to = (toMs * 22.05).roundToInt()
            return (from until to).maxOf { abs(data.getShort(44 + it * 2).toInt()) }
        }
        for (start in listOf(0, 125, 250)) assertTrue(peak(start + 10, start + 70) > 1000)
        assertEquals(0, peak(95, 120))
        assertEquals(0, peak(220, 245))
    }
}
