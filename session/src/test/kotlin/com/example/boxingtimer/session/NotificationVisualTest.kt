package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class NotificationVisualTest {
    private fun state(
        config: TrainingConfig = TrainingConfig(100, 100, 100, 3),
        phase: Phase? = Phase.ROUND,
        status: SessionStatus = SessionStatus.RUNNING,
        remaining: Long = 100_000,
        sampled: Long = 1_000_000,
        round: Long = 2,
        revision: Long = 1,
    ) = SessionState(initialized = true, config = config,
        training = TrainingSnapshot(1, status, phase, round, remaining, 0, config.totalMillis),
        revision = revision, sampledAtMillis = sampled,
        routine = RoutineReference("657c25e1-fdbf-4845-99bd-8143ab7387ad", "boxeo básico", 1))

    @Test fun `active timer uses exact monotonic deadline and applied routine`() {
        val model = NotificationProjection(NotificationActions()).project(state(remaining = 39_608))!!
        assertEquals(1_039_608L, model.deadlineElapsedMillis)
        assertEquals("boxeo básico", model.visual.routineName)
        assertEquals("Round 2 de 3", model.visual.roundLabel)
        assertEquals("Round", model.visual.phaseLabel)
        assertEquals("00:40", model.visual.frozenTime)
        assertEquals(SessionCommand.Pause, model.toggle!!.command)
    }

    @Test fun `unchanged bucket reuses model without publishing every second`() {
        val projection = NotificationProjection(NotificationActions())
        val first = projection.project(state())!!
        for (second in 1L..9) assertSame(first, projection.project(state(
            remaining = 100_000 - second * 1_000, sampled = 1_000_000 + second * 1_000)))
    }

    @Test fun `progress produces ten publications for a complete running phase with stable actions`() {
        val actions = NotificationActions()
        val projection = NotificationProjection(actions)
        val models = (0L..99_950L step 50).map { elapsed -> projection.project(state(
            remaining = 100_000 - elapsed, sampled = 1_000_000 + elapsed))!! }
        assertEquals(10, models.distinct().size)
        assertEquals((0..90 step 10).toList(), models.map { it.visual.progressPercent }.distinct())
        assertEquals(1, models.map { it.toggle!!.token }.distinct().size)
        assertEquals(1, models.map { it.stop!!.token }.distinct().size)
        val last = state(remaining = 50, sampled = 1_099_950)
        assertNotNull(actions.take(models.first().toggle!!.token, last))
        assertNull(actions.take(models.first().toggle!!.token, last))
    }

    @Test fun `short phases do not publish ten times a second but transitions remain immediate`() {
        val projection = NotificationProjection(NotificationActions())
        val config = TrainingConfig(0, 1, 1, 2)
        val first = projection.project(state(config, remaining = 1_000))!!
        for (elapsed in 50L..950L step 50) assertSame(first, projection.project(state(
            config, remaining = 1_000 - elapsed, sampled = 1_000_000 + elapsed)))
        val next = projection.project(state(config, phase = Phase.REST, remaining = 1_000, sampled = 1_001_000))!!
        assertEquals("Descanso", next.visual.phaseLabel)
        assertNotEquals(first.toggle!!.token, next.toggle!!.token)
    }

    @Test fun `pause freezes fractional second and resume derives new deadline from controller`() = runBlocking {
        val f = Fixture()
        val projection = NotificationProjection(NotificationActions())
        try {
            f.controller.initialize(); f.controller.execute(SessionCommand.Start)
            projection.project(f.controller.state.value)
            f.at(5_321); f.controller.execute(SessionCommand.Pause)
            val paused = projection.project(f.controller.state.value)!!
            assertNull(paused.deadlineElapsedMillis)
            assertEquals("00:10", paused.visual.frozenTime)
            assertEquals("Pausado · Preparación", paused.visual.phaseLabel)
            assertEquals(SessionCommand.Resume, paused.toggle!!.command)
            f.clock.now += 900_000; f.controller.tick()
            assertSame(paused, projection.project(f.controller.state.value))
            f.controller.execute(SessionCommand.Resume)
            val resumed = projection.project(f.controller.state.value)!!
            assertEquals(f.clock.now + 9_679L, resumed.deadlineElapsedMillis)
            assertEquals(paused.visual.progressPercent, resumed.visual.progressPercent)
            assertNotEquals(paused.toggle.token, resumed.toggle!!.token)
        } finally { f.close() }
    }

    @Test fun `real engine transitions reset progress and completion has no actions`() = runBlocking {
        val f = Fixture()
        val projection = NotificationProjection(NotificationActions())
        try {
            f.controller.initialize(); f.controller.execute(SessionCommand.Start)
            val labels = mutableListOf<String>()
            for (elapsed in listOf(0L, 15_000L, 30_000L, 45_000L)) {
                f.at(elapsed)
                val model = projection.project(f.controller.state.value)!!
                labels += model.visual.phaseLabel
                assertEquals(0, model.visual.progressPercent)
            }
            assertEquals(listOf("Preparación", "Round", "Descanso", "Round"), labels)
            f.at(60_000)
            val completed = projection.project(f.controller.state.value)!!
            assertEquals("Finalizado", completed.visual.phaseLabel)
            assertEquals("00:00", completed.visual.frozenTime)
            assertEquals(100, completed.visual.progressPercent)
            assertNull(completed.deadlineElapsedMillis)
            assertNull(completed.toggle); assertNull(completed.stop)
        } finally { f.close() }
    }

    @Test fun `unlimited rounds still have determinate phase progress`() {
        val model = NotificationProjection(NotificationActions()).project(state(
            config = TrainingConfig(0, 100, 15, null), round = 12, remaining = 50_000))!!
        assertEquals("Round 12 · Sin límite", model.visual.roundLabel)
        assertEquals(50, model.visual.progressPercent)
    }

    @Test fun `long applied name preserved without changing configuration or identity`() {
        val original = state().copy(routine = RoutineReference("657c25e1-fdbf-4845-99bd-8143ab7387ad", "Á".repeat(60), 4))
        val model = NotificationProjection(NotificationActions()).project(original)!!
        assertEquals("Á".repeat(60), model.visual.routineName)
        assertEquals(4L, original.routine!!.revision)
        assertEquals(3, original.config.rounds)
        assertEquals("Entrenamiento", NotificationProjection(NotificationActions()).project(original.copy(routine = null))!!.visual.routineName)
    }

    @Test fun `format rounds upwards without overflow and supports hours`() {
        assertEquals("00:00", notificationTime(0))
        assertEquals("00:01", notificationTime(1))
        assertEquals("00:40", notificationTime(39_608))
        assertEquals("1:00:00", notificationTime(3_599_999))
        assertEquals("24:00:00", notificationTime(86_400_000))
        assertEquals("00:00", notificationTime(-1))
        assertFalse(notificationTime(Long.MAX_VALUE).startsWith("-"))
    }

    @Test fun `maximum phase duration progress calculated without overflow`() {
        val config = TrainingConfig(86_400, 86_400, 86_400, 9_999)
        for (phase in Phase.entries) {
            assertEquals(50, notificationProgress(state(config, phase = phase, remaining = 43_200_000)))
            assertEquals(0, notificationProgress(state(config, phase = phase, remaining = Long.MAX_VALUE)))
            assertEquals(100, notificationProgress(state(config, phase = phase, remaining = -1)))
        }
        assertEquals(0, notificationProgress(state(TrainingConfig(0, 1, 0, 1), Phase.PREPARATION, remaining = 0)))
    }

    @Test fun `pause command bypasses publication throttle and invalidates old actions`() {
        val actions = NotificationActions()
        val projection = NotificationProjection(actions)
        val running = projection.project(state())!!
        val pausedState = state(status = SessionStatus.PAUSED, remaining = 99_900, sampled = 1_000_100, revision = 2)
        val paused = projection.project(pausedState)!!
        assertNull(paused.deadlineElapsedMillis)
        assertNull(actions.take(running.toggle!!.token, pausedState))
        assertNotNull(actions.take(paused.toggle!!.token, pausedState))
    }

    @Test fun `restored checkpoint is projected frozen without playing or writing`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.initialize(); f.controller.execute(SessionCommand.Start)
            f.at(5_321); f.controller.execute(SessionCommand.Pause)
            val recovered = Fixture(MemoryStore(f.store.value))
            try {
                recovered.controller.initialize()
                val writes = recovered.store.writes
                val model = NotificationProjection(NotificationActions()).project(recovered.controller.state.value)!!
                assertEquals("00:10", model.visual.frozenTime)
                assertNull(model.deadlineElapsedMillis)
                assertTrue(recovered.output.plays.isEmpty())
                assertEquals(writes, recovered.store.writes)
            } finally { recovered.close() }
        } finally { f.close() }
    }

    @Test fun `ready and stopped states have no notification`() {
        val projection = NotificationProjection(NotificationActions())
        assertNull(projection.project(SessionState()))
        assertNull(projection.project(state(status = SessionStatus.READY)))
        assertNull(projection.project(state(status = SessionStatus.STOPPED)))
    }

    @Test fun `custom publication success never calls fallback`() {
        var custom = 0; var standard = 0
        val publisher = NotificationFallbackPublisher({ true }, { fail<Unit>("No diagnostic expected") })
        repeat(3) { publisher.publish({ custom++ }, { standard++ }) }
        assertEquals(3, custom); assertEquals(0, standard)
    }

    @Test fun `recoverable construction or publication error falls back once and remains standard`() {
        for (failureDuringBuild in listOf(true, false)) {
            var custom = 0; var standard = 0; var diagnostics = 0; var built = false
            val publisher = NotificationFallbackPublisher({ it is IllegalArgumentException }, { diagnostics++ })
            publisher.publish({
                custom++
                if (failureDuringBuild) throw IllegalArgumentException("layout")
                built = true
                throw IllegalArgumentException("publicación")
            }, { standard++ })
            publisher.publish({ custom++ }, { standard++ })
            assertEquals(!failureDuringBuild, built)
            assertEquals(1, custom); assertEquals(2, standard); assertEquals(1, diagnostics)
        }
    }

    @Test fun `standard publication failure propagates to existing service recovery`() {
        val failure = IllegalStateException("servicio")
        val publisher = NotificationFallbackPublisher({ it is IllegalArgumentException }, {})
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            publisher.publish({ throw IllegalArgumentException("layout") }, { throw failure })
        })
    }

    @Test fun `genuine service failure and security failure never trigger visual fallback`() {
        for (failure in listOf(IllegalStateException("servicio"), SecurityException("permiso"))) {
            var standard = 0
            val publisher = NotificationFallbackPublisher({ it is IllegalArgumentException }, {})
            val thrown = assertThrows(RuntimeException::class.java) {
                publisher.publish({ throw failure }, { standard++ })
            }
            assertSame(failure, thrown); assertEquals(0, standard)
        }
    }
}
