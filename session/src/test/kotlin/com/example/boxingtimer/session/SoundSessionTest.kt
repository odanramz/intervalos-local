package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.io.*
import java.nio.file.Path

class SoundSessionTest {
    @TempDir lateinit var dir: Path
    private val ref = RoutineReference("00000000-0000-0000-0000-000000000001", "Mi rutina", 2)
    private suspend fun encode(value: StoredTraining): ByteArray = ByteArrayOutputStream().also { TrainingSerializer.writeTo(value, it) }.toByteArray()
    private fun version(bytes: ByteArray) = DataInputStream(ByteArrayInputStream(bytes)).let { it.readInt(); it.readInt() }

    @Test fun `default sessions keep old v1 and v2 and custom profiles use v3 with optional routine`() = runBlocking {
        for (routine in listOf(null, ref)) {
            val standard = StoredTraining(routine = routine)
            assertEquals(if (routine == null) 1 else 2, version(encode(standard)))
            assertEquals(standard, TrainingSerializer.readFrom(ByteArrayInputStream(encode(standard))))
            val custom = standard.copy(sounds = alternativeSounds)
            val bytes = encode(custom)
            assertEquals(3, version(bytes)); assertEquals(custom, TrainingSerializer.readFrom(ByteArrayInputStream(bytes)))
        }
    }
    @Test fun `v3 preserves exact checkpoint including consumed cues in every phase`() = runBlocking {
        val config = TrainingConfig(15, 15, 15, 2)
        for (at in listOf(5_000L, 20_000L, 35_000L)) {
            var now = 0L; val engine = TrainingEngine(config, { now })
            engine.start(); now = at; engine.poll(); engine.pause()
            val stored = StoredTraining(config, .4f, SavedPause("same", engine.pausedCheckpoint()), ref, alternativeSounds)
            assertEquals(stored, TrainingSerializer.readFrom(ByteArrayInputStream(encode(stored))))
        }
    }
    @Test fun `recreated custom pause restores silently and resume ignores changed global preferences`() = runBlocking {
        val file = dir.resolve("training.bin").toFile()
        val prefs = MemorySounds(alternativeSounds)
        val clock = FakeClock(0)
        var store = DataStoreSessionStore.create(file)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var output = FakeOutput()
        var controller = SessionController(clock, store, CueAudioPlayer(output, clock), scope, false, nextSounds = { prefs.read() })
        try {
            controller.execute(SessionCommand.Configure(TrainingConfig(0, 15, 15, 2)))
            controller.execute(SessionCommand.Start)
            clock.now = 5_000; controller.tick(); controller.execute(SessionCommand.Pause)
            val saved = store.read(); assertEquals(alternativeSounds, saved.sounds)
            assertEquals(10_000L, saved.pause!!.checkpoint.remainingMillis)
            controller.close(); store.close()
            prefs.profile = SoundProfile(); prefs.failed = true // Resume must not consult preferences at all.
            store = DataStoreSessionStore.create(file); output = FakeOutput(); clock.now = 0
            controller = SessionController(clock, store, CueAudioPlayer(output, clock), scope, false, nextSounds = { prefs.read() })
            val restored = controller.initialize()
            assertEquals(SessionStatus.PAUSED, restored.training?.status); assertEquals(alternativeSounds, restored.sounds)
            assertEquals(10_000L, restored.training?.remainingMillis); assertTrue(output.plays.isEmpty())
            assertTrue(controller.execute(SessionCommand.Resume).accepted); controller.tick()
            assertTrue(output.plays.isEmpty())
            clock.now = 7_000; controller.tick(); controller.tick()
            assertEquals(listOf(SoundClip.COUNTDOWN), output.plays.map { it.first })
            clock.now = 10_000; controller.tick()
            assertEquals(SoundClip.FINISH, output.plays.last().first) // Selected ascending rest.
        } finally { controller.close(); store.close(); scope.cancel() }
    }
    @Test fun `old paused files recover defaults even when new preferences differ`() = runBlocking {
        for (routine in listOf(null, ref)) {
            val config = TrainingConfig(0, 15, 15, 2)
            var now = 0L; val engine = TrainingEngine(config, { now }); engine.start(); now = 5_000; engine.poll(); engine.pause()
            val old = StoredTraining(config, .7f, SavedPause("old", engine.pausedCheckpoint()), routine)
            val bytes = encode(old); assertTrue(version(bytes) in 1..2)
            val store = MemoryStore(TrainingSerializer.readFrom(ByteArrayInputStream(bytes)))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val output = FakeOutput()
            val clock = FakeClock(0)
            val controller = SessionController(clock, store, CueAudioPlayer(output, clock), scope, false, nextSounds = { alternativeSounds })
            try {
                assertEquals(SoundProfile(), controller.initialize().sounds)
                controller.execute(SessionCommand.Resume); controller.tick(); assertTrue(output.plays.isEmpty())
                clock.now = 10_000; controller.tick(); assertEquals(SoundClip.REST, output.plays.last().first)
                assertEquals(routine, controller.state.value.routine)
            } finally { controller.close(); scope.cancel() }
        }
    }
    @Test fun `changing preferences only affects next start and keeps routine config and active epoch`() = runBlocking {
        val prefs = MemorySounds(); val store = MemoryStore(); val clock = FakeClock(0); val output = FakeOutput()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(clock, store, CueAudioPlayer(output, clock), scope, false, nextSounds = { prefs.read() })
        try {
            controller.execute(SessionCommand.Start); val active = controller.state.value
            val presenter = SoundsPresenter(prefs); presenter.load(); presenter.select(SoundUse.ROUND, SoundChoice.ASCENDING)
            assertEquals(active, controller.state.value)
            controller.execute(SessionCommand.Pause); presenter.defaults(); presenter.select(SoundUse.REST, SoundChoice.HIGH)
            assertEquals(SoundProfile(), controller.state.value.sounds)
            controller.execute(SessionCommand.Resume); assertEquals(SoundProfile(), controller.state.value.sounds)
            controller.execute(SessionCommand.Stop); controller.execute(SessionCommand.Start)
            assertEquals(prefs.profile, controller.state.value.sounds); assertEquals(active.config, controller.state.value.config)
        } finally { controller.close(); scope.cancel() }
    }
    @Test fun `failed preferences read refuses a new session without starting audio or clearing pause`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val output = FakeOutput(); val store = MemoryStore()
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(output), scope, false, nextSounds = { throw IOException("Sonidos ilegibles") })
        try {
            assertFalse(controller.execute(SessionCommand.Start).accepted)
            assertTrue(output.plays.isEmpty()); assertEquals(0, output.loads); assertEquals(0, store.writes)
            assertNotNull(controller.state.value.error)
        } finally { controller.close(); scope.cancel() }
    }
    @Test fun `restart snapshots new preferences and a failed restart retains old durable profile`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val store = MemoryStore(); val prefs = MemorySounds()
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(FakeOutput()), scope, false, nextSounds = { prefs.read() })
        try {
            controller.execute(SessionCommand.Start); prefs.profile = alternativeSounds
            assertTrue(controller.execute(SessionCommand.Restart).accepted)
            assertEquals(alternativeSounds, store.value.sounds)
            prefs.failed = true
            assertFalse(controller.execute(SessionCommand.Restart).accepted)
            assertEquals(alternativeSounds, store.value.sounds); assertNotNull(store.value.pause)
            assertEquals(SessionStatus.PAUSED, controller.state.value.training?.status)
            assertTrue(controller.execute(SessionCommand.Resume).accepted)
            assertEquals(alternativeSounds, controller.state.value.sounds)
        } finally { controller.close(); scope.cancel() }
    }
    @Test fun `failed session snapshot write prevents start with unpersisted sound profile`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val output = FakeOutput(); val store = MemoryStore().apply { failWrites = true }
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(output), scope, false, nextSounds = { alternativeSounds })
        try {
            assertFalse(controller.execute(SessionCommand.Start).accepted); assertTrue(output.plays.isEmpty())
            assertEquals(SoundProfile(), store.value.sounds); assertNull(controller.state.value.training)
        } finally { store.failWrites = false; controller.close(); scope.cancel() }
    }
    @Test fun `custom transitions preserve full warning countdown sequence and deduplication in every phase`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val output = FakeOutput(); val clock = FakeClock(0)
        val controller = SessionController(clock, MemoryStore(), CueAudioPlayer(output, clock), scope, false, nextSounds = { alternativeSounds })
        try {
            val request = controller.request(SessionCommand.Start)
            assertTrue(controller.execute(request).accepted); assertFalse(controller.execute(request).accepted)
            for (base in listOf(0L, 15_000L, 30_000L, 45_000L)) {
                if (base > 0) { clock.now = base; controller.tick() }
                for (offset in listOf(5_000L, 12_000L, 13_000L, 14_000L)) {
                    clock.now = base + offset; controller.tick(); controller.tick()
                }
            }
            clock.now = 60_000; controller.tick(); controller.tick()
            val warnings = listOf(SoundClip.WARNING, SoundClip.COUNTDOWN, SoundClip.COUNTDOWN, SoundClip.COUNTDOWN)
            assertEquals(listOf(SoundClip.PREPARATION) + warnings + listOf(SoundClip.REST) + warnings +
                listOf(SoundClip.FINISH) + warnings + listOf(SoundClip.REST) + warnings + SoundClip.ROUND, output.plays.map { it.first })
            assertEquals(SessionStatus.COMPLETED, controller.state.value.training?.status)
        } finally { controller.close(); scope.cancel() }
    }
    @Test fun `focus loss with selected sounds cannot pause or retry a consumed warning`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val output = FakeOutput(); val clock = FakeClock(0)
        val controller = SessionController(clock, MemoryStore(), CueAudioPlayer(output, clock), scope, false, nextSounds = { alternativeSounds })
        try {
            controller.execute(SessionCommand.Start); clock.now = 5_000; controller.tick()
            val before = output.plays.toList(); val epoch = controller.state.value.audioEpoch!!
            controller.audioInterrupted(epoch); controller.tick()
            assertEquals(SessionStatus.RUNNING, controller.state.value.training?.status); assertEquals(before, output.plays)
            controller.execute(SessionCommand.Pause); controller.execute(SessionCommand.Resume); controller.tick()
            controller.audioInterrupted(epoch); assertEquals(before, output.plays)
            assertEquals(SessionStatus.RUNNING, controller.state.value.training?.status)
        } finally { controller.close(); scope.cancel() }
    }
    @Test fun `phase alert switches and infinite rounds remain authoritative with custom sounds`() = runBlocking {
        val config = TrainingConfig(0, 15, 15, null, roundAlerts = PhaseAlerts(false, 10, false, false), restAlerts = PhaseAlerts(false, 10, false, false))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default); val output = FakeOutput(); val clock = FakeClock(0)
        val controller = SessionController(clock, MemoryStore(StoredTraining(config)), CueAudioPlayer(output, clock), scope, false, nextSounds = { alternativeSounds })
        try {
            controller.execute(SessionCommand.Start)
            for (time in 1..65) { clock.now = time * 1000L; controller.tick() }
            assertTrue(output.plays.isEmpty()); assertEquals(3L, controller.state.value.training?.round)
            assertEquals(SessionStatus.RUNNING, controller.state.value.training?.status)
        } finally { controller.close(); scope.cancel() }
    }
    @Test fun `catalog bytes and revisions do not change when preferences are stored and navigation protects draft`() = runBlocking {
        val file = dir.resolve("routines.bin").toFile(); val repo = RoutineRepository.create(file)
        val fixture = Fixture(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val routine = repo.create(RoutineDraft("Propia")); val before = file.readBytes()
            val prefs = DataStoreSoundPreferences.create(dir.resolve("sounds.bin").toFile())
            try { prefs.write(alternativeSounds) } finally { prefs.close() }
            assertArrayEquals(before, file.readBytes()); assertEquals(routine, repo.list().single())
            val presenter = RoutinesPresenter(repo, fixture.controller, scope)
            withTimeout(5000) { presenter.state.first { !it.loading } }
            presenter.page("routines"); presenter.edit(routine); presenter.change(presenter.state.value.form!!.copy(name = "Borrador"))
            presenter.page("sounds"); assertTrue(presenter.state.value.discard); assertEquals("routines", presenter.state.value.page)
            presenter.discard(false); assertEquals("Borrador", presenter.state.value.form!!.name)
            presenter.page("sounds"); presenter.discard(true); assertEquals("sounds", presenter.state.value.page)
        } finally { scope.cancel(); fixture.close(); repo.close() }
    }
}
