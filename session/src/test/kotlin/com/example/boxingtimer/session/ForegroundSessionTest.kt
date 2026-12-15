package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ForegroundSessionTest {
    private class Port : TrainingServicePort {
        var promoted = 0
        var deniedStart = false
        var failedNotification = false
        var visible = true
        var wakeHeld = false
        val notifications = mutableListOf<TrainingNotification>()
        val ends = mutableListOf<Boolean>()
        val errors = mutableListOf<String>()
        override fun promote() { if (deniedStart) throw SecurityException("denegado"); promoted++ }
        override fun show(notification: TrainingNotification) {
            if (failedNotification) throw IllegalStateException("fallo de notificación")
            if (visible) notifications.add(notification)
        }
        override fun wake(needed: Boolean) { wakeHeld = needed }
        override fun end(keepPausedNotification: Boolean) { ends.add(keepPausedNotification) }
        override fun error(message: String) { errors.add(message) }
    }
    private class Host {
        val f = Fixture()
        val port = Port()
        val actions = NotificationActions()
        var host = ForegroundSessionCoordinator(f.controller, actions, port)
        suspend fun send(command: SessionCommand): SessionGuard? {
            f.controller.initialize()
            val action = actions.issue(command, f.controller.state.value)
            host.attach()
            return host.dispatch(action.token)
        }
        suspend fun start() { send(SessionCommand.Start) }
        suspend fun close() { host.destroyed { true }; f.close() }
    }

    @Test fun `promotes before starting and uses the existing controller and sounds`() = runBlocking {
        val h = Host()
        try {
            h.f.controller.initialize()
            val action = h.actions.issue(SessionCommand.Start, h.f.controller.state.value)
            assertNull(h.host.dispatch(action.token))
            assertTrue(h.f.output.plays.isEmpty())
            h.host.attach()
            assertNull(h.f.controller.state.value.training)
            h.host.dispatch(action.token)
            assertEquals(1, h.port.promoted)
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
            assertEquals(SoundClip.PREPARATION, h.f.output.plays.single().first)
            assertTrue(h.port.wakeHeld)
        } finally { h.close() }
    }

    @Test fun `notification refreshes only at progress steps and immediately on phase boundary`() = runBlocking {
        val h = Host()
        try {
            h.start()
            val first = h.port.notifications.single()
            for (t in 1..14) { h.f.at(t * 1000L); h.host.refresh() }
            assertEquals(10, h.port.notifications.size)
            assertEquals(1, h.port.notifications.map { it.toggle!!.token }.distinct().size)
            assertEquals(115_000L, first.deadlineElapsedMillis)
            h.f.at(15_000); h.host.refresh()
            assertEquals(11, h.port.notifications.size)
            assertEquals("Round", h.port.notifications.last().detail)
            assertEquals(130_000L, h.port.notifications.last().deadlineElapsedMillis)
        } finally { h.close() }
    }

    @Test fun `pause freezes counter cancels audio and releases foreground and CPU`() = runBlocking {
        val h = Host()
        try {
            h.start(); h.f.at(5_321)
            val action = h.port.notifications.single().toggle!!
            h.host.dispatch(action.token)
            assertEquals(SessionStatus.PAUSED, h.f.controller.state.value.training?.status)
            assertTrue(h.f.controller.state.value.pauseSaved)
            assertFalse(h.port.wakeHeld)
            assertEquals(listOf(true), h.port.ends)
            val paused = h.port.notifications.last()
            assertNull(paused.deadlineElapsedMillis)
            assertEquals("Pausado · Preparación · 00:10", paused.detail)
            h.f.clock.now += 900_000
            h.f.controller.tick(); h.host.refresh()
            assertEquals(paused, h.port.notifications.last())
            assertEquals(9_679L, h.f.controller.state.value.training?.remainingMillis)
        } finally { h.close() }
    }

    @Test fun `new service resumes same paused engine without repeating consumed sounds`() = runBlocking {
        val h = Host()
        try {
            h.start(); h.f.at(5_000)
            h.send(SessionCommand.Pause)
            val resume = h.port.notifications.last().toggle!!
            val sounds = h.f.output.plays.size
            val id = h.f.controller.state.value.training!!.sessionId
            h.host = ForegroundSessionCoordinator(h.f.controller, h.actions, h.port)
            h.host.attach(); h.host.dispatch(resume.token)
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
            assertEquals(id, h.f.controller.state.value.training?.sessionId)
            assertEquals(sounds, h.f.output.plays.size)
            assertTrue(h.port.wakeHeld)
            assertNull(h.f.store.value.pause)
        } finally { h.close() }
    }

    @Test fun `paused notification survives normal service destruction and resumes`() = runBlocking {
        val h = Host()
        try {
            h.start(); h.send(SessionCommand.Pause)
            val resume = h.port.notifications.last().toggle!!
            val guard = h.f.controller.state.value.guard()
            h.host.destroyed { true }
            assertEquals(guard, h.f.controller.state.value.guard())
            h.host = ForegroundSessionCoordinator(h.f.controller, h.actions, h.port)
            h.host.attach(); h.host.dispatch(resume.token)
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
            assertTrue(h.port.wakeHeld)
        } finally { h.close() }
    }

    @Test fun `duplicate notification action is consumed only once`() = runBlocking {
        val h = Host()
        try {
            h.start()
            val restart = h.actions.issue(SessionCommand.Restart, h.f.controller.state.value)
            h.host.dispatch(restart.token)
            val session = h.f.controller.state.value.training!!.sessionId
            h.host.dispatch(restart.token)
            assertEquals(session, h.f.controller.state.value.training?.sessionId)
            assertEquals(2, h.f.output.plays.size)
        } finally { h.close() }
    }

    @Test fun `old phase action is rejected instead of pausing a later round`() = runBlocking {
        val h = Host()
        try {
            h.start()
            val old = h.port.notifications.single().toggle!!
            h.f.at(15_000); h.host.refresh()
            h.host.dispatch(old.token)
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
            assertEquals(Phase.ROUND, h.f.controller.state.value.training?.phase)
        } finally { h.close() }
    }

    @Test fun `controller guard rejects a racing command after token validation`() = runBlocking {
        val h = Host()
        try {
            h.start()
            val old = h.actions.issue(SessionCommand.Stop, h.f.controller.state.value)
            val validated = h.actions.take(old.token, h.f.controller.state.value)!!
            h.f.controller.execute(SessionCommand.Restart)
            assertFalse(h.f.controller.executeGuarded(validated.command, validated.guard).accepted)
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
        } finally { h.close() }
    }

    @Test fun `stop removes notification and leaves no paused checkpoint`() = runBlocking {
        val h = Host()
        try {
            h.start()
            h.host.dispatch(h.port.notifications.single().stop!!.token)
            assertEquals(SessionStatus.STOPPED, h.f.controller.state.value.training?.status)
            assertNull(h.f.store.value.pause)
            assertFalse(h.port.wakeHeld)
            assertEquals(listOf(false), h.port.ends)
        } finally { h.close() }
    }

    @Test fun `completion lets final sound finish before releasing resources`() = runBlocking {
        val h = Host()
        try {
            h.start(); h.f.at(60_000)
            val completed = h.host.refresh()!!
            assertEquals(SoundClip.FINISH, h.f.output.plays.last().first)
            assertTrue(h.port.ends.isEmpty())
            assertTrue(h.port.wakeHeld)
            assertNull(h.port.notifications.last().toggle)
            h.host.finish(completed)
            assertEquals(listOf(false), h.port.ends)
            assertFalse(h.port.wakeHeld)
            h.host.finish(completed)
            assertEquals(1, h.port.ends.size)
        } finally { h.close() }
    }

    @Test fun `old completion cleanup cannot stop a newly started session`() = runBlocking {
        val h = Host()
        try {
            h.start(); h.f.at(60_000)
            val old = h.host.refresh()!!
            h.send(SessionCommand.Start)
            h.host.finish(old)
            assertTrue(h.port.ends.isEmpty())
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
        } finally { h.close() }
    }

    @Test fun `explicit stop during final sound releases resources immediately`() = runBlocking {
        val h = Host()
        try {
            h.start(); h.f.at(60_000)
            val cleanup = h.host.refresh()!!
            h.send(SessionCommand.Stop)
            assertFalse(h.port.wakeHeld)
            assertEquals(listOf(false), h.port.ends)
            h.host.finish(cleanup)
            assertEquals(1, h.port.ends.size)
        } finally { h.close() }
    }

    @Test fun `destruction waits for accepted command then pauses without orphan execution`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        var saved = StoredTraining()
        val store = object : SessionStore {
            override suspend fun read() = saved
            override suspend fun write(value: StoredTraining) {
                entered.complete(Unit); proceed.await(); saved = value
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(FakeOutput()), scope, false)
        val actions = NotificationActions()
        val port = Port()
        val host = ForegroundSessionCoordinator(controller, actions, port)
        try {
            controller.initialize(); host.attach()
            val token = actions.issue(SessionCommand.Start, controller.state.value).token
            val start = launch { host.dispatch(token) }
            entered.await()
            val destroy = launch { host.destroyed { true } }
            proceed.complete(Unit)
            start.join(); destroy.join()
            assertEquals(SessionStatus.PAUSED, controller.state.value.training?.status)
            assertNotNull(saved.pause)
            assertFalse(port.wakeHeld)
        } finally { proceed.complete(Unit); controller.close(); scope.cancel() }
    }

    @Test fun `start restrictions leave no engine running and report error`() = runBlocking {
        val h = Host()
        try {
            h.port.deniedStart = true
            assertFalse(h.host.attach())
            h.host.dispatch("desconocido")
            assertNull(h.f.controller.state.value.training)
            assertFalse(h.port.wakeHeld)
            assertEquals(1, h.port.errors.size)
            assertTrue(h.f.output.plays.isEmpty())
        } finally { h.close() }
    }

    @Test fun `notification denial does not prevent foreground promotion or training`() = runBlocking {
        val h = Host()
        try {
            h.port.visible = false
            h.start()
            assertEquals(1, h.port.promoted)
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
            assertTrue(h.port.notifications.isEmpty())
            h.send(SessionCommand.Stop)
            assertFalse(h.port.wakeHeld)
        } finally { h.close() }
    }

    @Test fun `unexpected notification failure pauses instead of leaving orphan training`() = runBlocking {
        val h = Host()
        try {
            h.port.failedNotification = true
            h.start()
            assertEquals(SessionStatus.PAUSED, h.f.controller.state.value.training?.status)
            assertTrue(h.f.controller.state.value.pauseSaved)
            assertFalse(h.port.wakeHeld)
            assertFalse(h.host.attached)
            assertTrue(h.port.errors.isNotEmpty())
        } finally { h.close() }
    }

    @Test fun `destruction pauses and releases but cannot interrupt a replacement owner`() = runBlocking {
        val h = Host()
        try {
            h.start()
            h.host.destroyed { false }
            assertEquals(SessionStatus.RUNNING, h.f.controller.state.value.training?.status)
            h.host.destroyed { true }
            assertEquals(SessionStatus.PAUSED, h.f.controller.state.value.training?.status)
            assertTrue(h.f.controller.state.value.pauseSaved)
            assertFalse(h.port.wakeHeld)
        } finally { h.close() }
    }

    @Test fun `audio interruption keeps paused notification and releases CPU`() = runBlocking {
        val h = Host()
        try {
            h.start()
            h.f.controller.interrupt(h.f.controller.state.value.audioEpoch)
            h.host.refresh()
            assertEquals(listOf(true), h.port.ends)
            assertFalse(h.port.wakeHeld)
            assertNull(h.port.notifications.last().deadlineElapsedMillis)
        } finally { h.close() }
    }

    @Test fun `after process recreation old notification cannot resume saved session`() = runBlocking {
        val h = Host()
        try {
            h.start(); h.send(SessionCommand.Pause)
            val old = h.port.notifications.last().toggle!!.token
            h.host = ForegroundSessionCoordinator(h.f.controller, NotificationActions(), h.port)
            h.host.attach(); h.host.dispatch(old)
            assertEquals(SessionStatus.PAUSED, h.f.controller.state.value.training?.status)
            assertFalse(h.port.wakeHeld)
        } finally { h.close() }
    }

    @Test fun `null restart intent never starts or resumes a session`() = runBlocking {
        val h = Host()
        try {
            h.host.attach(); h.host.dispatch(null)
            assertNull(h.f.controller.state.value.training)
            assertTrue(h.f.output.plays.isEmpty())
            assertFalse(h.port.wakeHeld)
        } finally { h.close() }
    }

    @ParameterizedTest @ValueSource(ints = [26, 32, 33, 34, 36])
    fun `notification permission policy covers supported Android versions`(api: Int) {
        assertTrue(notificationVisible(api, true, true, true))
        assertEquals(api < 33, notificationVisible(api, false, true, true))
        assertFalse(notificationVisible(api, true, false, true))
        assertFalse(notificationVisible(api, true, true, false))
    }

    @Test fun `wake lease is bounded renewed sparingly and released on pause`() {
        val acquisitions = mutableListOf<Long>()
        var releases = 0
        val lease = WakeLease({ acquisitions.add(it) }, { releases++ })
        lease.update(false, 0)
        assertEquals(0, releases)
        lease.update(true, 0)
        repeat(299) { lease.update(true, (it + 1) * 1000L) }
        assertEquals(listOf(600_000L), acquisitions)
        lease.update(true, 300_000)
        assertEquals(2, acquisitions.size)
        lease.update(false, 300_001)
        lease.update(false, 300_002)
        assertEquals(1, releases)
        lease.update(true, 400_000)
        assertEquals(3, acquisitions.size)
    }

    @Test fun `unloaded audio can be prepared again without closing controller`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            f.controller.execute(SessionCommand.Pause)
            f.controller.releaseIdleAudio()
            f.controller.execute(SessionCommand.Resume)
            assertEquals(2, f.output.loads)
            assertEquals(SessionStatus.RUNNING, f.controller.state.value.training?.status)
            assertEquals(0, f.output.releases)
        } finally { f.close() }
    }
}
