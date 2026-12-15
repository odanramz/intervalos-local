package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.IOException

class SessionControllerTest {
    @Test fun `stateflow exposes real transitions to a collector`() = runBlocking {
        val f = Fixture()
        val statuses = mutableListOf<SessionStatus?>()
        val collector = launch(Dispatchers.Unconfined) {
            f.controller.state.map { it.training?.status }.distinctUntilChanged().collect { statuses.add(it) }
        }
        try {
            f.controller.execute(SessionCommand.Start)
            f.controller.execute(SessionCommand.Pause)
            f.controller.execute(SessionCommand.Resume)
            f.controller.execute(SessionCommand.Stop)
            assertEquals(listOf(null, SessionStatus.RUNNING, SessionStatus.PAUSED, SessionStatus.RUNNING,
                SessionStatus.PAUSED, SessionStatus.STOPPED), statuses)
        } finally { collector.cancelAndJoin(); f.close() }
    }

    @Test fun `automatic ticker continues after changing volume and closes cleanly`() = runBlocking {
        val clock = FakeClock()
        val output = FakeOutput()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(clock, MemoryStore(), CueAudioPlayer(output), scope)
        try {
            controller.execute(SessionCommand.Start)
            controller.execute(SessionCommand.SetVolume(0.2f))
            clock.now += 5_000
            withTimeout(3_000) { controller.state.first { it.training?.activeElapsedMillis == 5_000L } }
            assertEquals(SoundClip.WARNING to 0.2f, output.plays.last())
            controller.close()
            assertTrue(controller.state.value.closed)
            assertEquals(SessionStatus.PAUSED, controller.state.value.training?.status)
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `cancelling caller does not interrupt accepted persistence transaction`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var storedValue = StoredTraining()
        val store = object : SessionStore {
            override suspend fun read() = storedValue
            override suspend fun write(value: StoredTraining) {
                entered.complete(Unit)
                finish.await()
                storedValue = value
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(FakeOutput()), scope, false)
        val configured = TrainingConfig(rounds = 7)
        try {
            val caller = launch { controller.execute(SessionCommand.Configure(configured)) }
            entered.await()
            caller.cancel()
            finish.complete(Unit)
            caller.join()
            assertEquals(configured, storedValue.config)
            assertEquals(configured, controller.state.value.config)
        } finally { finish.complete(Unit); controller.close(); scope.cancel() }
    }

    @Test fun `changing training config during session is rejected without pausing`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            val old = f.controller.state.value.config
            val result = f.controller.execute(SessionCommand.Configure(TrainingConfig(rounds = 9)))
            assertFalse(result.accepted)
            assertEquals(old, result.state.config)
            assertEquals(SessionStatus.RUNNING, result.state.training?.status)
            assertNotNull(result.state.error)
        } finally { f.close() }
    }

    @Test fun `final audio failure never resurrects a completed session`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            f.output.focusGranted = false
            f.at(60_000)
            assertEquals(SessionStatus.COMPLETED, f.controller.state.value.training?.status)
            assertNotNull(f.controller.state.value.error)
            assertNull(f.store.value.pause)
            assertFalse(f.controller.execute(SessionCommand.Resume).accepted)
        } finally { f.close() }
    }

    @Test fun `only one session and duplicate restart request is harmless`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            val first = f.controller.state.value.audioEpoch
            assertFalse(f.controller.execute(SessionCommand.Start).accepted)
            assertEquals(first, f.controller.state.value.audioEpoch)
            val ticket = f.controller.request(SessionCommand.Restart)
            assertTrue(f.controller.execute(ticket).accepted)
            val second = f.controller.state.value.audioEpoch
            assertNotEquals(first, second)
            assertFalse(f.controller.execute(ticket).accepted)
            assertEquals(second, f.controller.state.value.audioEpoch)
            assertEquals(listOf(SoundClip.PREPARATION, SoundClip.PREPARATION), f.output.plays.map { it.first })
        } finally { f.close() }
    }

    @Test fun `concurrent replay of one ticket is applied once`() = runBlocking {
        val f = Fixture()
        try {
            val ticket = f.controller.request(SessionCommand.Start)
            val results = (1..40).map { async(Dispatchers.Default) { f.controller.execute(ticket) } }.awaitAll()
            assertEquals(1, results.count { it.accepted })
            assertEquals(1, f.output.plays.size)
            assertEquals(SessionStatus.RUNNING, f.controller.state.value.training?.status)
        } finally { f.close() }
    }

    @Test fun `stale requests and ticks cannot restart or affect new session`() = runBlocking {
        val f = Fixture()
        try {
            val oldTicket = f.controller.request(SessionCommand.Restart)
            f.controller.execute(SessionCommand.Start)
            val oldEpoch = f.controller.state.value.audioEpoch
            f.controller.execute(SessionCommand.Restart)
            assertFalse(f.controller.execute(oldTicket).accepted)
            f.clock.now += 5_000
            f.controller.tick(oldEpoch)
            f.controller.interrupt(oldEpoch)
            assertEquals(0L, f.controller.state.value.training?.activeElapsedMillis)
            assertEquals(SessionStatus.RUNNING, f.controller.state.value.training?.status)
            f.controller.tick()
            assertEquals(5_000L, f.controller.state.value.training?.activeElapsedMillis)
        } finally { f.close() }
    }

    @Test fun `all phase sounds and warning sequences are delivered once`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            for (base in listOf(0L, 15_000, 30_000, 45_000)) {
                if (base != 0L) { f.at(base); f.controller.tick() }
                for (offset in listOf(5_000L, 12_000, 13_000, 14_000)) {
                    f.at(base + offset); f.controller.tick()
                }
            }
            f.at(60_000); f.controller.tick()
            assertEquals(4, f.output.plays.count { it.first == SoundClip.WARNING })
            assertEquals(12, f.output.plays.count { it.first == SoundClip.COUNTDOWN })
            assertEquals(2, f.output.plays.count { it.first == SoundClip.ROUND })
            assertEquals(1, f.output.plays.count { it.first == SoundClip.REST })
            assertEquals(1, f.output.plays.count { it.first == SoundClip.FINISH })
            assertEquals(SessionStatus.COMPLETED, f.controller.state.value.training?.status)
            assertNull(f.store.value.pause)
        } finally { f.close() }
    }

    @Test fun `pause cancels audio and resume does not repeat warning`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            f.at(5_000)
            val count = f.output.plays.size
            val stops = f.output.stops
            f.controller.execute(SessionCommand.Pause)
            assertTrue(f.output.stops > stops)
            assertTrue(f.controller.state.value.pauseSaved)
            f.clock.now += 900_000
            f.controller.tick()
            assertEquals(count, f.output.plays.size)
            f.controller.execute(SessionCommand.Resume)
            f.controller.tick()
            assertEquals(count, f.output.plays.size)
            assertNull(f.store.value.pause)
            f.clock.now += 7_000
            f.controller.tick()
            assertEquals(SoundClip.COUNTDOWN, f.output.plays.last().first)
        } finally { f.close() }
    }

    @Test fun `failed pause save remains visible and can be retried`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            f.clock.now += 4321
            f.store.failWrites = true
            val failed = f.controller.execute(SessionCommand.Pause)
            assertFalse(failed.accepted)
            assertEquals(SessionStatus.PAUSED, failed.state.training?.status)
            assertFalse(failed.state.pauseSaved)
            assertNotNull(failed.state.error)
            f.store.failWrites = false
            assertTrue(f.controller.execute(SessionCommand.Pause).state.pauseSaved)
            assertEquals(10_679L, f.store.value.pause?.checkpoint?.remainingMillis)
        } finally { f.store.failWrites = false; f.close() }
    }

    @Test fun `failed resume cannot discard pause or start sounds`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            f.controller.execute(SessionCommand.Pause)
            f.store.failWrites = true
            val plays = f.output.plays.size
            val result = f.controller.execute(SessionCommand.Resume)
            assertFalse(result.accepted)
            assertEquals(SessionStatus.PAUSED, result.state.training?.status)
            assertTrue(result.state.pauseSaved)
            assertEquals(plays, f.output.plays.size)
            assertNotNull(f.store.value.pause)
        } finally { f.store.failWrites = false; f.close() }
    }

    @Test fun `audio load failure prevents starting and is retryable`() = runBlocking {
        val f = Fixture()
        try {
            f.output.loadSuccess = false
            assertFalse(f.controller.execute(SessionCommand.Start).accepted)
            assertNull(f.controller.state.value.training)
            assertTrue(f.output.plays.isEmpty())
            f.output.loadSuccess = true
            assertTrue(f.controller.execute(SessionCommand.Start).accepted)
        } finally { f.close() }
    }

    @Test fun `denied audio focus continues and reports omitted cue`() = runBlocking {
        val f = Fixture()
        try {
            f.output.focusGranted = false
            val result = f.controller.execute(SessionCommand.Start)
            assertEquals(SessionStatus.RUNNING, result.state.training?.status)
            assertFalse(result.state.pauseSaved)
            assertNotNull(result.state.error)
            assertTrue(f.output.plays.isEmpty())
            f.output.focusGranted = true
            f.controller.tick()
            assertTrue(f.output.plays.isEmpty())
            f.clock.now += 5_000
            f.controller.tick()
            assertEquals(SoundClip.WARNING, f.output.plays.single().first)
        } finally { f.close() }
    }

    @Test fun `explicit interruption pauses and never automatically resumes`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            val epoch = f.controller.state.value.audioEpoch
            f.clock.now += 100
            f.controller.interrupt(epoch)
            f.clock.now += 20_000
            f.controller.tick(epoch)
            assertEquals(SessionStatus.PAUSED, f.controller.state.value.training?.status)
            assertEquals(100L, f.controller.state.value.training?.activeElapsedMillis)
            assertTrue(f.controller.state.value.pauseSaved)
        } finally { f.close() }
    }

    @Test fun `stop clears persisted pause and cancels sound`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            f.controller.execute(SessionCommand.Pause)
            f.controller.execute(SessionCommand.Stop)
            assertNull(f.store.value.pause)
            assertEquals(SessionStatus.STOPPED, f.controller.state.value.training?.status)
            assertFalse(f.controller.execute(SessionCommand.Resume).accepted)
        } finally { f.close() }
    }

    @Test fun `independent phase settings and mute are respected`() = runBlocking {
        val silent = PhaseAlerts(false, 10, false, false)
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Configure(TrainingConfig(15, 15, 15, 2,
                preparationAlerts = silent, restAlerts = silent), 0.3f))
            f.controller.execute(SessionCommand.Start)
            f.at(5_000); f.at(12_000)
            assertTrue(f.output.plays.isEmpty())
            f.at(15_000)
            assertEquals(SoundClip.ROUND to 0.3f, f.output.plays.single())
            f.controller.execute(SessionCommand.SetVolume(0f))
            f.at(20_000); f.at(27_000)
            assertEquals(1, f.output.plays.size)
            assertEquals(SessionStatus.RUNNING, f.controller.state.value.training?.status)
        } finally { f.close() }
    }

    @Test fun `closing persists pause and rejects future commands`() = runBlocking {
        val f = Fixture()
        f.controller.execute(SessionCommand.Start)
        f.clock.now += 700
        f.close()
        assertEquals(700L, f.store.value.pause?.checkpoint?.activeElapsedMillis)
        assertTrue(f.controller.state.value.closed)
        assertEquals(1, f.output.releases)
        assertFalse(f.controller.execute(SessionCommand.Restart).accepted)
        f.controller.close()
        assertEquals(1, f.output.releases)
    }

    @Test fun `unreadable storage is reported and never replaced by defaults`() = runBlocking {
        var writes = 0
        val store = object : SessionStore {
            override suspend fun read(): StoredTraining = throw IOException("archivo dañado")
            override suspend fun write(value: StoredTraining) { writes++ }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(FakeOutput()), scope, false)
        try {
            assertFalse(controller.initialize().initialized)
            assertFalse(controller.execute(SessionCommand.Start).accepted)
            assertNotNull(controller.state.value.error)
            assertEquals(0, writes)
        } finally { controller.close(); scope.cancel() }
    }
}
