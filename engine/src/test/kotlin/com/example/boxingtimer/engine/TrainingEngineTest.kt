package com.example.boxingtimer.engine

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.util.Random

class TrainingEngineTest {
    private class FakeClock(var time: Long = 50_000L) : MonotonicClock {
        override fun nowMillis() = time
        fun advance(millis: Long) { time += millis }
    }
    private class Fixture(config: TrainingConfig = TrainingConfig(15, 15, 15, 2), grace: Long = 250) {
        val clock = FakeClock()
        val engine = TrainingEngine(config, clock, grace)
        val initial = engine.start()
        fun at(elapsed: Long): EngineUpdate {
            clock.time = 50_000 + elapsed
            return engine.poll()
        }
    }

    @Test fun `starts ready and ignores inappropriate controls`() {
        val engine = TrainingEngine(TrainingConfig(), FakeClock())
        listOf(engine.poll(), engine.pause(), engine.resume(), engine.stop()).forEach {
            assertEquals(SessionStatus.READY, it.snapshot.status)
            assertNull(it.snapshot.phase)
            assertTrue(it.cues.isEmpty())
        }
    }

    @Test fun `phase boundaries and final round have no final rest`() {
        val f = Fixture(TrainingConfig(5, 12, 4, 2))
        assertEquals(Phase.PREPARATION, f.initial.snapshot.phase)
        assertEquals(1L, f.at(4_999).snapshot.remainingMillis)
        val round1 = f.at(5_000)
        assertEquals(Phase.ROUND, round1.snapshot.phase)
        assertEquals(12_000L, round1.snapshot.remainingMillis)
        assertEquals(CueKind.PHASE_START, round1.cues.single().id.kind)
        val rest = f.at(17_000)
        assertEquals(Phase.REST, rest.snapshot.phase)
        assertEquals(1L, rest.snapshot.round)
        assertEquals(2L, f.at(21_000).snapshot.round)
        assertEquals(1L, f.at(32_999).snapshot.remainingMillis)
        val done = f.at(33_000)
        assertEquals(SessionStatus.COMPLETED, done.snapshot.status)
        assertNull(done.snapshot.phase)
        assertEquals(0L, done.snapshot.remainingMillis)
        assertEquals(CueKind.FINISHED, done.cues.single().id.kind)
        assertTrue(f.at(33_000).cues.isEmpty())
        assertTrue(f.at(100_000).cues.isEmpty())
    }

    @ParameterizedTest @EnumSource(Phase::class)
    fun `each phase emits warning then three individual countdowns then transition`(phase: Phase) {
        val f = Fixture()
        val start = when (phase) { Phase.PREPARATION -> 0L; Phase.ROUND -> 15_000L; Phase.REST -> 30_000L }
        if (start > 0) f.at(start)
        assertTrue(f.at(start + 4_999).cues.isEmpty())
        val warning = f.at(start + 5_000).cues.single()
        assertEquals(phase, warning.phase)
        assertEquals(CueKind.WARNING, warning.id.kind)
        assertEquals(3, warning.beepCount)
        assertTrue(f.at(start + 5_000).cues.isEmpty())
        for (second in 3 downTo 1) {
            val cue = f.at(start + 15_000 - second * 1_000).cues.single()
            assertEquals(CueKind.COUNTDOWN, cue.id.kind)
            assertEquals(second, cue.id.countdownSecond)
            assertEquals(1, cue.beepCount)
            assertTrue(f.engine.poll().cues.isEmpty())
        }
        assertEquals(CueKind.PHASE_START, f.at(start + 15_000).cues.single().id.kind)
    }

    @Test fun `fractional pause preserves remaining milliseconds and suppresses all cues`() {
        val f = Fixture()
        f.clock.advance(4_321)
        val paused = f.engine.pause()
        assertEquals(10_679L, paused.snapshot.remainingMillis)
        assertEquals(SessionStatus.PAUSED, paused.snapshot.status)
        f.clock.advance(86_400_000)
        assertEquals(paused, f.engine.poll())
        assertEquals(paused, f.engine.pause())
        assertTrue(f.engine.resume().cues.isEmpty())
        f.clock.advance(678)
        assertTrue(f.engine.poll().cues.isEmpty())
        f.clock.advance(1)
        assertEquals(CueKind.WARNING, f.engine.poll().cues.single().id.kind)
        assertEquals(10_000L, f.engine.poll().snapshot.remainingMillis)
    }

    @Test fun `pause on warning consumes it without sound or replay`() {
        val f = Fixture()
        f.clock.advance(5_000)
        assertTrue(f.engine.pause().cues.isEmpty())
        f.clock.advance(20_000)
        f.engine.resume()
        assertTrue(f.engine.poll().cues.isEmpty())
        f.clock.advance(7_000)
        assertEquals(3, f.engine.poll().cues.single().id.countdownSecond)
    }

    @Test fun `pause at boundary freezes next phase and at final deadline completes silently`() {
        val f = Fixture(TrainingConfig(2, 4, 0, 1))
        f.clock.advance(2_000)
        val paused = f.engine.pause()
        assertEquals(Phase.ROUND, paused.snapshot.phase)
        assertEquals(4_000L, paused.snapshot.remainingMillis)
        assertTrue(paused.cues.isEmpty())
        f.engine.resume()
        f.clock.advance(4_000)
        val done = f.engine.pause()
        assertEquals(SessionStatus.COMPLETED, done.snapshot.status)
        assertTrue(done.cues.isEmpty())
    }

    @Test fun `stop freezes session and reset does not auto start`() {
        val f = Fixture()
        f.clock.advance(777)
        val stopped = f.engine.stop()
        assertEquals(SessionStatus.STOPPED, stopped.snapshot.status)
        f.clock.advance(100_000)
        assertEquals(stopped, f.engine.poll())
        assertEquals(stopped, f.engine.resume())
        assertEquals(stopped, f.engine.start())
        assertEquals(stopped, f.engine.stop())
        val reset = f.engine.reset()
        assertEquals(SessionStatus.READY, reset.snapshot.status)
        assertEquals(0L, reset.snapshot.activeElapsedMillis)
        assertTrue(reset.cues.isEmpty())
        assertEquals(Phase.PREPARATION, f.engine.start().snapshot.phase)
    }

    @Test fun `restart begins full preparation with distinct event identities`() {
        val f = Fixture()
        val original = f.initial.cues.single().id
        f.at(35_000)
        val restarted = f.engine.restart()
        assertEquals(Phase.PREPARATION, restarted.snapshot.phase)
        assertEquals(15_000L, restarted.snapshot.remainingMillis)
        assertEquals(1L, restarted.snapshot.round)
        assertNotEquals(original, restarted.cues.single().id)
    }

    @Test fun `duplicate start or resume cannot reset or consume pending warning`() {
        val f = Fixture()
        f.clock.advance(5_000)
        assertTrue(f.engine.start().cues.isEmpty())
        assertTrue(f.engine.resume().cues.isEmpty())
        assertEquals(CueKind.WARNING, f.engine.poll().cues.single().id.kind)
        assertEquals(10_000L, f.engine.poll().snapshot.remainingMillis)
    }

    @Test fun `zero preparation and rest skip directly to rounds`() {
        val f = Fixture(TrainingConfig(0, 1, 0, 3))
        assertEquals(Phase.ROUND, f.initial.snapshot.phase)
        assertEquals(2L, f.at(1_000).snapshot.round)
        assertEquals(3L, f.at(2_000).snapshot.round)
        assertEquals(SessionStatus.COMPLETED, f.at(3_000).snapshot.status)
    }

    @Test fun `single round ignores configured rest`() {
        val f = Fixture(TrainingConfig(0, 2, 60, 1))
        assertEquals(2_000L, f.initial.snapshot.totalMillis)
        assertEquals(SessionStatus.COMPLETED, f.at(2_000).snapshot.status)
    }

    @Test fun `infinite mode catches up billions of rounds in constant time`() {
        val f = Fixture(TrainingConfig(0, 1, 1, null))
        val result = f.at(4_000_000_000_123L)
        assertEquals(SessionStatus.RUNNING, result.snapshot.status)
        assertEquals(2_000_000_001L, result.snapshot.round)
        assertEquals(877L, result.snapshot.remainingMillis)
        assertNull(result.snapshot.totalMillis)
        assertEquals(1, result.cues.size)
        assertEquals(123L, result.cues.single().latenessMillis)
    }

    @Test fun `late polling changes state without replaying obsolete cues`() {
        val f = Fixture()
        val result = f.at(35_800)
        assertEquals(Phase.REST, result.snapshot.phase)
        assertEquals(9_200L, result.snapshot.remainingMillis)
        assertTrue(result.cues.isEmpty())
        assertEquals(3, f.at(42_000).cues.single().id.countdownSecond)
    }

    @ParameterizedTest @ValueSource(longs = [0, 1, 249, 250])
    fun `cue within grace is emitted once with measured lateness`(delay: Long) {
        val f = Fixture()
        val cue = f.at(5_000 + delay).cues.single()
        assertEquals(CueKind.WARNING, cue.id.kind)
        assertEquals(delay, cue.latenessMillis)
        assertEquals(5_000L, cue.scheduledElapsedMillis)
        assertEquals(55_000 + delay, cue.observedAtMillis)
        assertTrue(f.engine.poll().cues.isEmpty())
    }

    @Test fun `cue beyond grace and late finish are discarded`() {
        val f = Fixture()
        assertTrue(f.at(5_251).cues.isEmpty())
        val finished = f.at(60_251)
        assertEquals(SessionStatus.COMPLETED, finished.snapshot.status)
        assertTrue(finished.cues.isEmpty())
        assertEquals(60_000L, finished.snapshot.activeElapsedMillis)
    }

    @ParameterizedTest @ValueSource(ints = [1, 2, 3])
    fun `countdown has priority over coincident warning`(seconds: Int) {
        val f = Fixture(TrainingConfig(0, 15, 0, 1,
            roundAlerts = PhaseAlerts(warningSeconds = seconds)))
        val cue = f.at(15_000L - seconds * 1_000).cues.single()
        assertEquals(CueKind.COUNTDOWN, cue.id.kind)
        assertEquals(seconds, cue.id.countdownSecond)
    }

    @ParameterizedTest @ValueSource(ints = [1, 3, 10])
    fun `phase entry has priority when phase duration equals cue threshold`(duration: Int) {
        val f = Fixture(TrainingConfig(0, duration, 0, 1))
        assertEquals(1, f.initial.cues.size)
        assertEquals(CueKind.PHASE_START, f.initial.cues.single().id.kind)
        assertTrue(f.engine.poll().cues.isEmpty())
    }

    @Test fun `disabled higher priority cue allows warning at entry`() {
        val f = Fixture(TrainingConfig(0, 10, 0, 1,
            roundAlerts = PhaseAlerts(transitionEnabled = false)))
        assertEquals(CueKind.WARNING, f.initial.cues.single().id.kind)
    }

    @Test fun `phase policies are independent and warning lead is configurable`() {
        val silent = PhaseAlerts(false, 10, false, false)
        val f = Fixture(TrainingConfig(15, 15, 15, 2,
            preparationAlerts = silent,
            roundAlerts = PhaseAlerts(warningSeconds = 7, countdownEnabled = false),
            restAlerts = PhaseAlerts(warningEnabled = false)))
        assertTrue(f.initial.cues.isEmpty())
        assertTrue(f.at(5_000).cues.isEmpty())
        assertTrue(f.at(12_000).cues.isEmpty())
        assertEquals(CueKind.PHASE_START, f.at(15_000).cues.single().id.kind)
        assertTrue(f.at(20_000).cues.isEmpty())
        assertEquals(CueKind.WARNING, f.at(23_000).cues.single().id.kind)
        assertTrue(f.at(27_000).cues.isEmpty())
        assertTrue(f.at(35_000).cues.isEmpty())
        assertEquals(CueKind.COUNTDOWN, f.at(42_000).cues.single().id.kind)
    }

    @Test fun `warning longer than phase omitted and finish can be silent`() {
        val f = Fixture(TrainingConfig(0, 5, 0, 1, finishSoundEnabled = false))
        assertTrue(f.at(1_000).cues.isEmpty())
        assertEquals(CueKind.COUNTDOWN, f.at(2_000).cues.single().id.kind)
        assertTrue(f.at(5_000).cues.isEmpty())
    }

    @Test fun `irregular updates over many rounds never accumulate drift`() {
        val config = TrainingConfig(17, 180, 60, 999)
        val f = Fixture(config)
        val random = Random(71)
        var elapsed = 0L
        val seen = mutableSetOf<CueId>()
        while (elapsed < config.totalMillis!!) {
            elapsed = minOf(config.totalMillis!!, elapsed + 1 + random.nextInt(8_000))
            val result = f.at(elapsed)
            assertEquals(elapsed, result.snapshot.activeElapsedMillis)
            result.cues.forEach { assertTrue(seen.add(it.id), "Evento duplicado: ${it.id}") }
            if (elapsed < config.totalMillis!! && elapsed >= 17_000) {
                val relative = elapsed - 17_000
                val cycleOffset = relative % 240_000
                val expectedPhase = if (cycleOffset < 180_000) Phase.ROUND else Phase.REST
                val expectedRemaining = if (expectedPhase == Phase.ROUND) 180_000 - cycleOffset
                    else 240_000 - cycleOffset
                assertEquals(expectedPhase, result.snapshot.phase)
                assertEquals(expectedRemaining, result.snapshot.remainingMillis)
                assertEquals(relative / 240_000 + 1, result.snapshot.round)
            }
        }
        assertEquals(SessionStatus.COMPLETED, f.engine.poll().snapshot.status)
    }

    @Test fun `many fractional pauses do not accumulate drift`() {
        val f = Fixture(TrainingConfig(0, 180, 0, 1))
        repeat(1_000) {
            f.clock.advance(17)
            f.engine.pause()
            f.clock.advance(123_456)
            f.engine.resume()
        }
        assertEquals(17_000L, f.engine.poll().snapshot.activeElapsedMillis)
        assertEquals(163_000L, f.engine.poll().snapshot.remainingMillis)
    }

    @Test fun `remaining seconds rounds up without finishing early`() {
        val f = Fixture(TrainingConfig(0, 15, 0, 1))
        assertEquals(15L, f.at(1).snapshot.remainingSeconds)
        assertEquals(14L, f.at(1_000).snapshot.remainingSeconds)
        assertEquals(1L, f.at(14_999).snapshot.remainingSeconds)
        assertEquals(0L, f.at(15_000).snapshot.remainingSeconds)
    }

    @Test fun `clock regression rejected without changing timer state`() {
        val f = Fixture()
        val before = f.at(123)
        f.clock.time--
        assertThrows<IllegalStateException> { f.engine.poll() }
        f.clock.time++
        assertEquals(before.snapshot, f.engine.poll().snapshot)
    }

    @Test fun `large clock origin does not overflow phase deadlines`() {
        val clock = FakeClock(Long.MAX_VALUE - 20_000)
        val engine = TrainingEngine(TrainingConfig(0, 60, 0, null), clock)
        engine.start()
        clock.advance(10_000)
        assertEquals(50_000L, engine.poll().snapshot.remainingMillis)
    }

    @Test fun `invalid configurations and clocks are rejected`() {
        assertThrows<IllegalArgumentException> { TrainingConfig(roundSeconds = 0) }
        assertThrows<IllegalArgumentException> { TrainingConfig(preparationSeconds = -1) }
        assertThrows<IllegalArgumentException> { TrainingConfig(restSeconds = -1) }
        assertThrows<IllegalArgumentException> { TrainingConfig(rounds = 0) }
        assertThrows<IllegalArgumentException> { TrainingConfig(rounds = 10_000) }
        assertThrows<IllegalArgumentException> { TrainingConfig(roundSeconds = 86_401) }
        assertThrows<IllegalArgumentException> { PhaseAlerts(warningSeconds = 0) }
        assertThrows<IllegalArgumentException> { TrainingEngine(TrainingConfig(), FakeClock(), 1_000) }
        assertThrows<IllegalStateException> { TrainingEngine(TrainingConfig(), FakeClock(-1)).start() }
    }
}
