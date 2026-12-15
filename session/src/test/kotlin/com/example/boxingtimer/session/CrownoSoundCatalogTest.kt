package com.example.boxingtimer.session

import androidx.datastore.core.CorruptionException
import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.io.*
import java.nio.file.Path
import java.util.zip.CRC32

class CrownoSoundCatalogTest {
    @TempDir lateinit var directory: Path
    private val full = AvailableSounds(SoundClip.entries.toSet())
    private val custom = SoundProfile(SoundChoice.CROWNO_BELL_THREE, SoundChoice.CROWNO_BUZZER, SoundChoice.CROWNO_ALERT)

    @Test fun `all eleven resources are available without private opt in`() {
        assertEquals(11, AvailableSounds().clips.size)
        assertEquals(AvailableSounds().clips,full.clips)
        assertFalse(full.clips.any { it.privateResource })
        assertEquals(custom,full.effective(custom))
    }

    @Test fun `new default profile uses whistle for preparation and countdown`() {
        assertEquals(SoundChoice.CROWNO_WHISTLE,crownoDefaults().preparation)
        assertEquals(crownoDefaults().preparation,crownoDefaults().countdown)
        assertEquals(5,SoundChoice.entries.count { it.id.startsWith("crowno.") })
    }

    @Test fun `CROWNO catalog has five distinct transition choices and compatible warnings`() {
        for (use in listOf(SoundUse.ROUND, SoundUse.REST, SoundUse.FINISH)) {
            assertEquals(8, full.options(use).size)
            assertEquals(5, full.options(use).count { it.id.startsWith("crowno.") })
        }
        for (use in listOf(SoundUse.PREPARATION, SoundUse.WARNING, SoundUse.COUNTDOWN)) {
            assertEquals(2, full.options(use).size)
            assertTrue(SoundProfile().choice(use) in full.options(use))
        }
    }

    @ParameterizedTest @EnumSource(SoundChoice::class, names = ["CROWNO_ALERT", "CROWNO_BELL_ONE", "CROWNO_BELL_THREE", "CROWNO_BUZZER", "CROWNO_WHISTLE"])
    fun `each CROWNO choice persists and restores defaults without touching a session`(choice: SoundChoice) = runBlocking {
        val file = directory.resolve("${choice.id}.bin").toFile()
        var store = DataStoreSoundPreferences.create(file)
        try {
            val presenter = SoundsPresenter(store, full); presenter.load()
            for (use in listOf(SoundUse.ROUND, SoundUse.REST, SoundUse.FINISH)) presenter.select(use, choice)
            assertEquals(crownoDefaults().copy(round = choice, rest = choice, finish = choice), presenter.state.value.profile)
        } finally { store.close() }
        store = DataStoreSoundPreferences.create(file)
        try {
            assertEquals(crownoDefaults().copy(round = choice, rest = choice, finish = choice), store.read())
            val presenter = SoundsPresenter(store, full); presenter.load(); presenter.defaults()
            assertEquals(crownoDefaults(), store.read())
        } finally { store.close() }
    }

    @Test fun `unknown sound ids recover individual defaults but known incompatible roles and bad crc fail`() = runBlocking {
        fun bytes(id: String): ByteArray {
            val buffer = ByteArrayOutputStream()
            DataOutputStream(buffer).apply {
                writeInt(0x42545350); writeInt(1); writeUTF(id)
                writeUTF(SoundChoice.CROWNO_BUZZER.id); writeUTF(SoundChoice.HIGH.id)
            }
            val payload = buffer.toByteArray()
            DataOutputStream(buffer).writeLong(CRC32().apply { update(payload) }.value)
            return buffer.toByteArray()
        }
        val unknown = bytes("future.sound.v99")
        assertEquals(SoundProfile(SoundChoice.HIGH, SoundChoice.CROWNO_BUZZER, SoundChoice.HIGH),
            SoundPreferencesSerializer.readFrom(ByteArrayInputStream(unknown)))
        assertThrows<CorruptionException> { SoundPreferencesSerializer.readFrom(ByteArrayInputStream(bytes(SoundChoice.TRIPLE.id))) }
        unknown[12] = (unknown[12].toInt() xor 1).toByte()
        assertThrows<CorruptionException> { SoundPreferencesSerializer.readFrom(ByteArrayInputStream(unknown)) }
    }

    @Test fun `CROWNO checkpoint restores exact profile and consumed warning without consulting new preferences`() = runBlocking {
        val clock = FakeClock(0); val file = directory.resolve("session.bin").toFile()
        var store = DataStoreSessionStore.create(file)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var output = FakeOutput()
        var controller = SessionController(clock, store, CueAudioPlayer(output, clock, full), scope, false, nextSounds = { custom })
        try {
            controller.execute(SessionCommand.Configure(TrainingConfig(0, 15, 15, 2)))
            controller.execute(SessionCommand.Start)
            assertEquals(SoundClip.CROWNO_BELL_THREE, output.plays.single().first)
            clock.now = 5000; controller.tick(); controller.execute(SessionCommand.Pause)
            val before = store.read()
            controller.close(); store.close()
            store = DataStoreSessionStore.create(file); output = FakeOutput(); clock.now = 0
            controller = SessionController(clock, store, CueAudioPlayer(output, clock, full), scope, false,
                nextSounds = { error("Recovery must not read global preferences") })
            assertEquals(SessionStatus.PAUSED, controller.initialize().training?.status)
            assertEquals(before, store.read()); assertEquals(custom, controller.state.value.sounds)
            assertTrue(output.plays.isEmpty())
            controller.execute(SessionCommand.Resume); controller.tick(); assertTrue(output.plays.isEmpty())
            clock.now = 7000; controller.tick(); controller.tick()
            assertEquals(listOf(SoundClip.COUNTDOWN), output.plays.map { it.first })
            clock.now = 10000; controller.tick()
            assertEquals(SoundClip.CROWNO_BUZZER, output.plays.last().first)
            controller.execute(SessionCommand.Stop)
        } finally { controller.close(); store.close(); scope.cancel() }
    }

    @Test fun `CROWNO v3 session resumes in public build with checkpoint profile retained`() = runBlocking {
        var now = 0L; val config = TrainingConfig(0, 15, 15, 2)
        val engine = TrainingEngine(config, { now }); engine.start(); now = 5000; engine.poll(); engine.pause()
        val stored = StoredTraining(config, .7f, SavedPause("private", engine.pausedCheckpoint()), sounds = custom)
        val encoded = ByteArrayOutputStream(); TrainingSerializer.writeTo(stored, encoded)
        val store = MemoryStore(TrainingSerializer.readFrom(ByteArrayInputStream(encoded.toByteArray())))
        val output = FakeOutput(); val clock = FakeClock(0); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(clock, store, CueAudioPlayer(output, clock), scope, false)
        try {
            controller.initialize(); assertEquals(custom, controller.state.value.sounds)
            controller.execute(SessionCommand.Resume); assertTrue(output.plays.isEmpty())
            clock.now = 10000; controller.tick()
            assertEquals(SoundClip.CROWNO_BUZZER, output.plays.last().first)
            assertEquals(custom, store.read().sounds)
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `future identifier in a valid v3 checkpoint does not discard pause or other known sounds`() = runBlocking {
        var now = 0L; val config = TrainingConfig(15, 45, 15, 2)
        val engine = TrainingEngine(config, { now }); engine.start(); now = 20000; engine.poll(); engine.pause()
        val stored = StoredTraining(config, .7f, SavedPause("future", engine.pausedCheckpoint()), sounds = custom)
        val buffer = ByteArrayOutputStream(); TrainingSerializer.writeTo(stored, buffer)
        val payload = buffer.toByteArray().dropLast(8).toByteArray()
        val oldId = custom.round.id.toByteArray()
        val offset = (0..payload.size - oldId.size).first { payload.copyOfRange(it, it + oldId.size).contentEquals(oldId) }
        // Same UTF length, unknown namespace; keep every checkpoint/configuration byte intact.
        payload[offset] = 'x'.code.toByte()
        val changed = ByteArrayOutputStream(); changed.write(payload)
        DataOutputStream(changed).writeLong(CRC32().apply { update(payload) }.value)
        val restored = TrainingSerializer.readFrom(ByteArrayInputStream(changed.toByteArray()))
        assertEquals(stored.pause, restored.pause); assertEquals(config, restored.config)
        assertEquals(custom.copy(round = SoundChoice.HIGH), restored.sounds)
    }

    @Test fun `CROWNO profile maps phases and fixed warnings without changing single engine events`() = runBlocking {
        val output = FakeOutput(); val player = CueAudioPlayer(output, catalog = full)
        player.configure(custom); player.prepare(); val epoch = AudioEpoch("phases", 1); player.activate(epoch)
        val events = listOf(
            CueKind.PHASE_START to Phase.PREPARATION, CueKind.WARNING to Phase.PREPARATION,
            CueKind.COUNTDOWN to Phase.PREPARATION, CueKind.PHASE_START to Phase.ROUND,
            CueKind.WARNING to Phase.ROUND, CueKind.COUNTDOWN to Phase.ROUND,
            CueKind.PHASE_START to Phase.REST, CueKind.WARNING to Phase.REST,
            CueKind.COUNTDOWN to Phase.REST, CueKind.FINISHED to null,
        )
        events.forEachIndexed { index, (kind, phase) ->
            val cue = TrainingCue(CueId(1, index.toLong(), kind, if (kind == CueKind.COUNTDOWN) 3 else null), phase, 1, 0, 0, 0)
            assertEquals(AudioResult.PLAYED, player.play(epoch, cue, .7f))
            assertEquals(AudioResult.IGNORED, player.play(epoch, cue, .7f))
        }
        assertEquals(listOf(SoundClip.PREPARATION, SoundClip.WARNING, SoundClip.COUNTDOWN,
            SoundClip.CROWNO_BELL_THREE, SoundClip.WARNING, SoundClip.COUNTDOWN,
            SoundClip.CROWNO_BUZZER, SoundClip.WARNING, SoundClip.COUNTDOWN, SoundClip.CROWNO_ALERT), output.plays.map { it.first })
        player.close()
    }

    @Test fun `multi hit bell remains one event and stale epochs or repeated cues never replay`() = runBlocking {
        val output = FakeOutput(); val player = CueAudioPlayer(output, catalog = full)
        player.configure(custom); player.prepare()
        val epoch = AudioEpoch("bells", 1); player.activate(epoch)
        val cue = TrainingCue(CueId(1, 1, CueKind.PHASE_START), Phase.ROUND, 1, 0, 0, 0)
        assertEquals(AudioResult.PLAYED, player.play(epoch, cue, .7f))
        repeat(4) { assertEquals(AudioResult.IGNORED, player.play(epoch, cue, .7f)) }
        player.silence(); val resumed = epoch.copy(generation = 2); player.activate(resumed)
        assertEquals(AudioResult.IGNORED, player.play(resumed, cue, .7f))
        assertEquals(AudioResult.IGNORED, player.play(epoch, cue.copy(id = CueId(1, 2, CueKind.PHASE_START)), .7f))
        assertEquals(listOf(SoundClip.CROWNO_BELL_THREE to .7f), output.plays)
        player.close(); assertEquals(1, output.releases)
    }

    @Test fun `CROWNO sound interruption never pauses or retries an expired cue`() = runBlocking {
        val output = FakeOutput(); val clock = FakeClock(0); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(clock, MemoryStore(), CueAudioPlayer(output, clock, full), scope, false, nextSounds = { custom })
        try {
            controller.execute(SessionCommand.Configure(TrainingConfig(0, 15, 15, 2)))
            controller.execute(SessionCommand.Start)
            val epoch = controller.state.value.audioEpoch!!
            controller.audioInterrupted(epoch)
            assertEquals(SessionStatus.RUNNING, controller.state.value.training?.status)
            controller.tick(); assertEquals(1, output.plays.size)
            clock.now = 1000; controller.tick()
            assertEquals(14000L, controller.state.value.training?.remainingMillis)
            assertTrue(controller.execute(SessionCommand.Pause).accepted)
            assertTrue(controller.execute(SessionCommand.Resume).accepted)
            assertEquals(1, output.plays.size)
            assertTrue(controller.execute(SessionCommand.Stop).accepted)
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `load failure and denied focus do not queue CROWNO cues for later replay`() = runBlocking {
        for (notLoaded in listOf(true, false)) {
            val output = FakeOutput().apply { loadSuccess = !notLoaded; focusGranted = false }
            val player = CueAudioPlayer(output, catalog = full); player.configure(custom); player.prepare()
            val epoch = AudioEpoch("failed", 1); player.activate(epoch)
            val cue = TrainingCue(CueId(1, 1, CueKind.PHASE_START), Phase.ROUND, 1, 0, 0, 0)
            assertEquals(if (notLoaded) AudioResult.NOT_READY else AudioResult.NO_FOCUS, player.play(epoch, cue, .7f))
            output.loadSuccess = true; output.focusGranted = true; player.prepare()
            assertEquals(AudioResult.IGNORED, player.play(epoch, cue, .7f)); assertTrue(output.plays.isEmpty())
            player.close()
        }
    }

    @Test fun `completion grace keeps public timing and bounds CROWNO final samples without delaying engine`() {
        val state = SessionState(sounds = custom)
        assertEquals(1116L, completionAudioGraceMillis(state, full))
        assertEquals(1116L, completionAudioGraceMillis(state, AvailableSounds()))
        for (choice in full.options(SoundUse.FINISH)) {
            val grace = completionAudioGraceMillis(state.copy(sounds = custom.copy(finish = choice)), full)
            assertTrue(grace >= choice.clip.durationMillis + 100)
            assertTrue(grace in 800..3477)
        }
        assertEquals(800L, completionAudioGraceMillis(state.copy(volume = 0f), full))
        assertEquals(800L, completionAudioGraceMillis(state.copy(config = state.config.copy(finishSoundEnabled = false)), full))
        var now = 0L; val engine = TrainingEngine(TrainingConfig(0, 1, 0, 1), { now })
        engine.start(); now = 1000
        assertEquals(SessionStatus.COMPLETED, engine.poll().snapshot.status)
    }
}
