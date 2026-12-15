package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SessionAudioTest {
    private fun cue(kind: CueKind = CueKind.WARNING, index: Long = 1, phase: Phase = Phase.ROUND) =
        TrainingCue(CueId(1, index, kind, if (kind == CueKind.COUNTDOWN) 3 else null), phase, 1, 0, 0, 0)
    private val epoch = AudioEpoch("sesión", 1)

    @Test fun `one warning produces one triple sample and duplicates are ignored`() = runBlocking {
        val output = FakeOutput()
        val audio = CueAudioPlayer(output)
        audio.prepare(); audio.activate(epoch)
        assertEquals(AudioResult.PLAYED, audio.play(epoch, cue(), 0.5f))
        repeat(10) { assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(), 0.5f)) }
        assertEquals(listOf(SoundClip.WARNING to 0.5f), output.plays)
        assertEquals(1, output.focusRequests)
    }

    @Test fun `pause invalidates pending epoch and resume retains consumed cues`() = runBlocking {
        val output = FakeOutput()
        val audio = CueAudioPlayer(output)
        audio.prepare(); audio.activate(epoch)
        audio.play(epoch, cue(), 1f)
        audio.silence()
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(CueKind.COUNTDOWN), 1f))
        val resumed = epoch.copy(generation = 2)
        audio.activate(resumed)
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(CueKind.COUNTDOWN), 1f))
        assertEquals(AudioResult.IGNORED, audio.play(resumed, cue(), 1f))
        assertEquals(AudioResult.PLAYED, audio.play(resumed, cue(CueKind.COUNTDOWN), 1f))
        assertEquals(2, output.plays.size)
    }

    @Test fun `new session resets deduplication but rejects old session epoch`() = runBlocking {
        val output = FakeOutput()
        val audio = CueAudioPlayer(output)
        audio.prepare(); audio.activate(epoch)
        audio.play(epoch, cue(), 1f)
        val newEpoch = AudioEpoch("otra sesión", 2)
        audio.activate(newEpoch)
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(), 1f))
        assertEquals(AudioResult.PLAYED, audio.play(newEpoch, cue(), 1f))
    }

    @Test fun `old phase events are rejected after advancing`() = runBlocking {
        val audio = CueAudioPlayer(FakeOutput())
        audio.prepare(); audio.activate(epoch)
        audio.play(epoch, cue(index = 200_000), 1f)
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(index = 1), 1f))
    }

    @Test fun `unloaded sounds are discarded rather than queued for later playback`() = runBlocking {
        val output = FakeOutput()
        val audio = CueAudioPlayer(output)
        audio.activate(epoch)
        assertEquals(AudioResult.NOT_READY, audio.play(epoch, cue(), 1f))
        audio.prepare()
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(), 1f))
        assertTrue(output.plays.isEmpty())
    }

    @Test fun `focus denied and muted cues are consumed and never retried`() = runBlocking {
        val output = FakeOutput()
        val audio = CueAudioPlayer(output)
        audio.prepare(); audio.activate(epoch)
        assertEquals(AudioResult.MUTED, audio.play(epoch, cue(), 0f))
        assertEquals(0, output.focusRequests)
        output.focusGranted = false
        val countdown = cue(CueKind.COUNTDOWN)
        assertEquals(AudioResult.NO_FOCUS, audio.play(epoch, countdown, 1f))
        output.focusGranted = true
        assertEquals(AudioResult.IGNORED, audio.play(epoch, countdown, 1f))
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(), 1f))
        assertTrue(output.plays.isEmpty())
    }

    @Test fun `play failure abandons focus and is not retried`() = runBlocking {
        val output = FakeOutput().apply { playSuccess = false }
        val audio = CueAudioPlayer(output)
        audio.prepare(); audio.activate(epoch)
        val before = output.stops
        assertEquals(AudioResult.FAILED, audio.play(epoch, cue(), 1f))
        assertTrue(output.stops > before)
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(), 1f))
    }

    @Test fun `distinct transitions map to distinct clips`() = runBlocking {
        val output = FakeOutput()
        val audio = CueAudioPlayer(output)
        audio.prepare(); audio.activate(epoch)
        Phase.entries.forEachIndexed { i, phase ->
            audio.play(epoch, cue(CueKind.PHASE_START, i.toLong(), phase), 1f)
        }
        audio.play(epoch, cue(CueKind.FINISHED, 3), 1f)
        assertEquals(listOf(SoundClip.PREPARATION, SoundClip.ROUND, SoundClip.REST, SoundClip.FINISH),
            output.plays.map { it.first })
    }

    @Test fun `load once volume validation and release are explicit`() = runBlocking {
        val output = FakeOutput()
        val audio = CueAudioPlayer(output)
        audio.prepare(); audio.prepare(); audio.activate(epoch)
        assertEquals(1, output.loads)
        assertThrows<IllegalArgumentException> { audio.play(epoch, cue(), Float.NaN) }
        assertThrows<IllegalArgumentException> { audio.play(epoch, cue(), 1.1f) }
        audio.close(); audio.close()
        assertEquals(1, output.releases)
        assertEquals(AudioResult.IGNORED, audio.play(epoch, cue(), 1f))
    }
}
