package com.example.boxingtimer.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class PausedCheckpointTest {
    @ParameterizedTest @ValueSource(longs = [0, 5_000, 12_000, 15_000, 35_123, 45_000])
    fun `restore every phase and consumed boundary without replay`(elapsed: Long) {
        var now = 900_000L
        val original = TrainingEngine(TrainingConfig(15, 15, 15, 2), { now })
        original.start()
        now += elapsed
        original.poll()
        val paused = original.pause()
        val checkpoint = original.pausedCheckpoint()
        var newClock = 1L // Simula otro arranque del teléfono.
        val restored = TrainingEngine.restorePaused(checkpoint) { newClock }
        assertEquals(paused.snapshot, restored.poll().snapshot)
        assertTrue(restored.poll().cues.isEmpty())
        newClock += 999_999
        assertEquals(paused.snapshot, restored.poll().snapshot)
        assertTrue(restored.resume().cues.isEmpty())
        assertTrue(restored.poll().cues.isEmpty())
        newClock += 100
        assertEquals(elapsed + 100, restored.poll().snapshot.activeElapsedMillis)
    }

    @Test fun `only paused checkpoints can be exported`() {
        val engine = TrainingEngine(TrainingConfig(), { 0 })
        assertThrows<IllegalStateException> { engine.pausedCheckpoint() }
        engine.start()
        assertThrows<IllegalStateException> { engine.pausedCheckpoint() }
        engine.stop()
        assertThrows<IllegalStateException> { engine.pausedCheckpoint() }
    }

    @Test fun `inconsistent persisted values are rejected`() {
        val engine = TrainingEngine(TrainingConfig(), { 0 })
        engine.start(); engine.pause()
        val point = engine.pausedCheckpoint()
        listOf(point.copy(round = 99), point.copy(phase = Phase.REST),
            point.copy(remainingMillis = 1), point.copy(consumedThroughMillis = -1),
            point.copy(sessionId = 0), point.copy(activeElapsedMillis = -1),
            point.copy(cueGraceMillis = 1000)).forEach {
            assertThrows<IllegalArgumentException> { TrainingEngine.restorePaused(it) { 0 } }
        }
    }

    @Test fun `restoration retains custom cue tolerance`() {
        val engine = TrainingEngine(TrainingConfig(), { 0 }, 17)
        engine.start(); engine.pause()
        assertEquals(17, TrainingEngine.restorePaused(engine.pausedCheckpoint()) { 0 }.cueGraceMillis)
    }
}
