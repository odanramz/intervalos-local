package com.example.boxingtimer.session

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking

private class PreviewFake : PreviewOutput {
    data class Pending(val ready: () -> Unit, val ended: () -> Unit, val failed: () -> Unit)
    val pending = mutableListOf<Pending>()
    val clips = mutableListOf<SoundClip>()
    var plays = 0; var stops = 0; var focus = true; var failPrepare = false
    override fun prepare(clip: SoundClip, volume: Float, ready: () -> Unit, ended: () -> Unit, failed: () -> Unit) {
        if (failPrepare) error("No carga")
        clips += clip; pending += Pending(ready, ended, failed)
    }
    override fun play(): Boolean { plays++; return focus }
    override fun stop() { stops++ }
}

class SoundPreviewTest {
    @Test fun `all five CROWNO previews are separate from selection and cancel preceding generations`() {
        val full = AvailableSounds(SoundClip.entries.toSet())
        val output = PreviewFake(); val preview = SoundPreview(output, full) { true }; preview.visible(true)
        val preferences = MemorySounds()
        for (choice in SoundChoice.entries.filter { it.id.startsWith("crowno.") }) {
            preview.play(choice, .7f)
            val current = output.pending.last()
            output.pending.dropLast(1).forEach { it.ready(); it.ended(); it.failed() }
            assertEquals(choice, preview.state.value.sound)
            current.ready(); current.ready()
        }
        assertEquals(5, output.plays); assertEquals(5, output.clips.distinct().size)
        assertEquals(0, preferences.writes); assertEquals(SoundProfile(), preferences.profile)
        preview.visible(false); output.pending.last().ready()
        assertEquals(5, output.plays); assertNull(preview.state.value.sound)
    }

    @Test fun `failed CROWNO resource load cannot acquire focus or play a sample`() {
        val output = PreviewFake().apply { failPrepare = true }; val preview = SoundPreview(output) { true }; preview.visible(true)
        preview.play(SoundChoice.CROWNO_BELL_THREE, .7f)
        assertTrue(output.pending.isEmpty()); assertEquals(0, output.plays)
        assertNotNull(preview.state.value.message)
    }

    @Test fun `CROWNO preview focus loss releases sample and cannot restart after navigation or session start`() {
        var allowed = true
        val output = PreviewFake(); val preview = SoundPreview(output, AvailableSounds(SoundClip.entries.toSet())) { allowed }
        preview.visible(true); preview.play(SoundChoice.CROWNO_BUZZER, .7f)
        output.pending.single().ready(); output.pending.single().failed()
        assertNull(preview.state.value.sound); assertNotNull(preview.state.value.message)
        output.pending.single().ready(); assertEquals(1, output.plays)
        preview.play(SoundChoice.CROWNO_BELL_ONE, .7f); allowed = false
        output.pending.last().ready(); assertEquals(1, output.plays); assertNull(preview.state.value.sound)
    }

    @Test fun `preview requires visible screen and permitted idle session`() {
        val output = PreviewFake(); var allowed = true; val preview = SoundPreview(output) { allowed }
        preview.play(SoundChoice.HIGH, 1f); assertTrue(output.pending.isEmpty())
        preview.visible(true); allowed = false; preview.play(SoundChoice.HIGH, 1f)
        assertTrue(output.pending.isEmpty()); assertNotNull(preview.state.value.message)
    }
    @Test fun `double tap does not prepare or play twice and completion releases sample`() {
        val output = PreviewFake(); val preview = SoundPreview(output) { true }; preview.visible(true)
        repeat(3) { preview.play(SoundChoice.TRIPLE, 0.7f) }
        assertEquals(listOf(SoundClip.WARNING), output.clips)
        repeat(2) { output.pending.single().ready() }; assertEquals(1, output.plays)
        output.pending.single().ended(); assertNull(preview.state.value.sound); assertTrue(output.stops >= 2)
    }
    @Test fun `navigation background or rotation invalidates pending callbacks`() {
        val output = PreviewFake(); val preview = SoundPreview(output) { true }; preview.visible(true)
        preview.play(SoundChoice.HIGH, 1f); preview.visible(false)
        output.pending.single().ready(); output.pending.single().failed()
        assertEquals(0, output.plays); assertEquals(SoundPreviewState(), preview.state.value)
        preview.visible(true); assertEquals(0, output.plays)
    }
    @Test fun `new sample ignores old ready completion and focus loss callbacks`() {
        val output = PreviewFake(); val preview = SoundPreview(output) { true }; preview.visible(true)
        preview.play(SoundChoice.HIGH, 1f); preview.play(SoundChoice.ASCENDING, 1f)
        output.pending.first().ready(); output.pending.first().ended(); output.pending.first().failed()
        assertEquals(SoundChoice.ASCENDING, preview.state.value.sound); assertEquals(0, output.plays)
        output.pending.last().ready(); assertEquals(1, output.plays)
    }
    @Test fun `starting a session before load completes prevents playback`() {
        val output = PreviewFake(); var allowed = true; val preview = SoundPreview(output) { allowed }; preview.visible(true)
        preview.play(SoundChoice.HIGH, 1f); allowed = false; preview.stop()
        output.pending.single().ready(); assertEquals(0, output.plays)
    }
    @Test fun `permission is rechecked on ready even before explicit cancellation`() {
        val output = PreviewFake(); var allowed = true; val preview = SoundPreview(output) { allowed }; preview.visible(true)
        preview.play(SoundChoice.HIGH, 1f); allowed = false; output.pending.single().ready()
        assertEquals(0, output.plays); assertNull(preview.state.value.sound)
    }
    @Test fun `denied focus and load errors are visible and never queued for retry`() {
        val output = PreviewFake().apply { focus = false }; val preview = SoundPreview(output) { true }; preview.visible(true)
        preview.play(SoundChoice.HIGH, 1f); output.pending.single().ready()
        assertNotNull(preview.state.value.message); assertNull(preview.state.value.sound)
        output.pending.single().ready(); assertEquals(1, output.plays)
        output.failPrepare = true; preview.play(SoundChoice.SINGLE, 1f)
        assertNotNull(preview.state.value.message); assertNull(preview.state.value.sound)
    }
    @Test fun `muted preview does not load or acquire focus`() {
        val output = PreviewFake(); val preview = SoundPreview(output) { true }; preview.visible(true)
        preview.play(SoundChoice.HIGH, 0f)
        assertTrue(output.pending.isEmpty()); assertEquals(0, output.plays); assertNotNull(preview.state.value.message)
    }
    @Test fun `shared preview policy rejects running paused uninitialized closed and service cleanup`() {
        val engine = TrainingEngine(TrainingConfig(), { 0 })
        val ready = SessionState(initialized = true)
        assertTrue(ready.canPreviewSounds(false))
        assertFalse(ready.canPreviewSounds(true))
        assertFalse(ready.copy(initialized = false).canPreviewSounds(false))
        assertFalse(ready.copy(closed = true).canPreviewSounds(false))
        assertFalse(ready.copy(training = engine.start().snapshot).canPreviewSounds(false))
        assertFalse(ready.copy(training = engine.pause().snapshot).canPreviewSounds(false))
        assertTrue(ready.copy(training = engine.stop().snapshot).canPreviewSounds(false))
    }
    @Test fun `preview errors and callbacks cannot mutate training state audio epoch or focus`() = runBlocking {
        val fixture = Fixture()
        try {
            fixture.controller.initialize()
            val output = PreviewFake()
            val preview = SoundPreview(output) { fixture.controller.state.value.canPreviewSounds(false) }
            preview.visible(true); val before = fixture.controller.state.value
            preview.play(SoundChoice.ASCENDING, 1f); output.pending.single().ready(); output.pending.single().failed()
            assertEquals(before, fixture.controller.state.value)
            assertEquals(0, fixture.output.focusRequests); assertTrue(fixture.output.plays.isEmpty())
            fixture.controller.execute(SessionCommand.Start); val running = fixture.controller.state.value
            preview.play(SoundChoice.HIGH, 1f)
            assertEquals(running, fixture.controller.state.value); assertEquals(1, output.pending.size)
        } finally { fixture.close() }
    }
}
