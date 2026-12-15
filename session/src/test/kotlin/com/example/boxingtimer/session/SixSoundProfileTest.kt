package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.io.*

class SixSoundProfileTest {
    private val full = AvailableSounds(SoundClip.entries.toSet())
    private val six = SoundProfile(SoundChoice.CROWNO_BELL_ONE, SoundChoice.CROWNO_WHISTLE,
        SoundChoice.CROWNO_BUZZER, SoundChoice.CROWNO_WHISTLE, SoundChoice.CROWNO_ALERT,
        SoundChoice.CROWNO_WHISTLE)
    private suspend fun encode(s: StoredTraining) = ByteArrayOutputStream().also { TrainingSerializer.writeTo(s, it) }.toByteArray()

    @ParameterizedTest @EnumSource(SoundUse::class)
    fun `each category saves independently previews existing clip and restores defaults`(use: SoundUse) = runBlocking {
        val store = MemorySounds(); val presenter = SoundsPresenter(store, full); presenter.load()
        presenter.select(use, six.choice(use))
        assertEquals(six.choice(use), store.profile.choice(use))
        SoundUse.entries.filter { it != use }.forEach { assertEquals(SoundProfile().choice(it), store.profile.choice(it)) }
        val bytes = ByteArrayOutputStream(); SoundPreferencesSerializer.writeTo(store.profile, bytes)
        assertEquals(store.profile, SoundPreferencesSerializer.readFrom(ByteArrayInputStream(bytes.toByteArray())))
        presenter.defaults(); assertEquals(crownoDefaults(), store.profile)
    }

    @Test fun `v1 preferences retain three choices with defaults for new categories`() = runBlocking {
        val old = SoundProfile(SoundChoice.CROWNO_BELL_ONE, SoundChoice.CROWNO_WHISTLE, SoundChoice.CROWNO_BUZZER)
        val bytes = ByteArrayOutputStream(); SoundPreferencesSerializer.writeTo(old, bytes)
        assertEquals(1, DataInputStream(ByteArrayInputStream(bytes.toByteArray())).let { it.readInt(); it.readInt() })
        assertEquals(old, SoundPreferencesSerializer.readFrom(ByteArrayInputStream(bytes.toByteArray())))
        val extended = ByteArrayOutputStream(); SoundPreferencesSerializer.writeTo(six, extended)
        assertEquals(2, DataInputStream(ByteArrayInputStream(extended.toByteArray())).let { it.readInt(); it.readInt() })
        assertEquals(six, SoundPreferencesSerializer.readFrom(ByteArrayInputStream(extended.toByteArray())))
    }

    @ParameterizedTest @EnumSource(Phase::class)
    fun `one warning sample at ten and three short whistles at three two one in every phase`(phase: Phase) = runBlocking {
        var now = 0L; val engine = TrainingEngine(TrainingConfig(15,15,15,2), { now })
        val output = FakeOutput(); val audio = CueAudioPlayer(output, { now }, full)
        audio.configure(six); audio.prepare(); val epoch = AudioEpoch("six", 1); audio.activate(epoch)
        fun emit(update: EngineUpdate) { update.cues.forEach { cue -> audio.play(epoch, cue, .7f); audio.play(epoch, cue, .7f) } }
        emit(engine.start())
        val start = when(phase) { Phase.PREPARATION -> 0L; Phase.ROUND -> 15000L; Phase.REST -> 30000L }
        if (start > 0) { now = start; emit(engine.poll()) }
        output.plays.clear()
        for (offset in listOf(5000L,12000L,13000L,14000L)) { now = start + offset; emit(engine.poll()) }
        assertEquals(listOf(SoundClip.CROWNO_ALERT, SoundClip.CROWNO_WHISTLE,
            SoundClip.CROWNO_WHISTLE, SoundClip.CROWNO_WHISTLE), output.plays.map { it.first })
        audio.silence(); assertTrue(output.stops > 0); audio.close()
    }

    @Test fun `v4 checkpoint freezes six choices and recovers silently despite changed global preferences`() = runBlocking {
        val clock = FakeClock(0); val store = MemoryStore(); val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val prefs = MemorySounds(six); var output = FakeOutput()
        var controller = SessionController(clock, store, CueAudioPlayer(output,clock,full),scope,false,nextSounds={prefs.read()})
        try {
            controller.execute(SessionCommand.Configure(TrainingConfig(15,15,15,2))); controller.execute(SessionCommand.Start)
            assertEquals(SoundClip.CROWNO_WHISTLE,output.plays.single().first)
            clock.now=5000; controller.tick(); controller.execute(SessionCommand.Pause)
            val bytes=encode(store.read()); assertEquals(4,DataInputStream(ByteArrayInputStream(bytes)).let { it.readInt();it.readInt() })
            val saved=TrainingSerializer.readFrom(ByteArrayInputStream(bytes)); assertEquals(six,saved.sounds)
            controller.close(); store.value=saved; prefs.profile=SoundProfile(); output=FakeOutput(); clock.now=0
            controller=SessionController(clock,store,CueAudioPlayer(output,clock,full),scope,false,nextSounds={prefs.read()})
            assertEquals(SessionStatus.PAUSED,controller.initialize().training?.status); assertTrue(output.plays.isEmpty())
            controller.execute(SessionCommand.Resume); controller.tick(); assertTrue(output.plays.isEmpty())
            clock.now=7000; controller.tick(); controller.tick(); assertEquals(SoundClip.CROWNO_WHISTLE,output.plays.single().first)
            controller.audioInterrupted(controller.state.value.audioEpoch!!)
            assertEquals(SessionStatus.RUNNING,controller.state.value.training?.status)
            controller.execute(SessionCommand.Stop); assertEquals(six,store.read().sounds)
        } finally {controller.close();scope.cancel()}
    }

    @Test fun `public build resolves six CROWNO choices without fallback or rewriting`() {
        assertEquals(six,AvailableSounds().effective(six)); assertEquals(SoundChoice.CROWNO_ALERT,six.warning)
        assertEquals(listOf(SoundChoice.TRIPLE,SoundChoice.CROWNO_ALERT),AvailableSounds().options(SoundUse.WARNING))
        assertEquals(setOf(SoundChoice.SINGLE,SoundChoice.CROWNO_WHISTLE),full.options(SoundUse.COUNTDOWN).toSet())
        assertEquals(setOf(SoundChoice.TRIPLE,SoundChoice.CROWNO_ALERT),full.options(SoundUse.WARNING).toSet())
        assertTrue(full.options(SoundUse.COUNTDOWN).all { it.clip.durationMillis < 1000 })
    }

    @Test fun `unknown new field uses its default while preserving other six profile fields`() = runBlocking {
        val bytes=ByteArrayOutputStream(); SoundPreferencesSerializer.writeTo(six,bytes)
        val raw=bytes.toByteArray();val id=six.warning.id.toByteArray()
        val offset=(0..raw.size-id.size).first { raw.copyOfRange(it,it+id.size).contentEquals(id) }
        raw[offset]='x'.code.toByte()
        val payload=raw.copyOfRange(0,raw.size-8);val out=ByteArrayOutputStream();out.write(payload)
        DataOutputStream(out).writeLong(java.util.zip.CRC32().apply { update(payload) }.value)
        assertEquals(six.copy(warning=SoundChoice.TRIPLE),SoundPreferencesSerializer.readFrom(ByteArrayInputStream(out.toByteArray())))
    }
}
