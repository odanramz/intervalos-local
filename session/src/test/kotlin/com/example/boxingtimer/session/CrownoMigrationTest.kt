package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.*
import java.nio.file.Path
import java.util.zip.CRC32

class CrownoMigrationTest {
    @TempDir lateinit var directory: Path
    private val replacements = linkedMapOf(
        "local.btp.alert.v1" to SoundChoice.CROWNO_ALERT,
        "local.btp.bell1.v1" to SoundChoice.CROWNO_BELL_ONE,
        "local.btp.bell2.v1" to SoundChoice.CROWNO_BELL_THREE,
        "local.btp.bell3.v1" to SoundChoice.CROWNO_BELL_THREE,
        "local.btp.buzzer.v1" to SoundChoice.CROWNO_BUZZER,
        "local.btp.horn.v1" to SoundChoice.CROWNO_BUZZER,
        "local.btp.warning.v1" to SoundChoice.CROWNO_ALERT,
        "local.btp.whistle.v1" to SoundChoice.CROWNO_WHISTLE,
        "local.btp.short.v1" to SoundChoice.CROWNO_WHISTLE,
    )
    private fun crc(payload: ByteArray) = ByteArrayOutputStream().also {
        it.write(payload); DataOutputStream(it).writeLong(CRC32().apply { update(payload) }.value)
    }.toByteArray()
    private fun preferenceBytes(ids: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeInt(0x42545350); writeInt(if (ids.size == 6) 2 else 1)
            ids.forEach { writeUTF(it) }
        }
        return crc(out.toByteArray())
    }
    private suspend fun roundTrip(profile: SoundProfile): SoundProfile {
        val out = ByteArrayOutputStream(); SoundPreferencesSerializer.writeTo(profile, out)
        return SoundPreferencesSerializer.readFrom(ByteArrayInputStream(out.toByteArray()))
    }

    @ParameterizedTest @ValueSource(strings = ["alert", "bell1", "bell2", "bell3", "buzzer", "horn", "warning", "whistle", "short"])
    fun `every removed id maps once to a present compatible resource without losing other fields`(name: String) = runBlocking {
        val id = "local.btp.$name.v1"
        for (use in SoundUse.entries) {
            val ids = SoundUse.entries.map { if (it == use) id else SoundProfile().choice(it).id }
            val read = SoundPreferencesSerializer.readFrom(ByteArrayInputStream(preferenceBytes(ids)))
            val replacement = replacements.getValue(id)
            val expected = if (use in replacement.uses) replacement else crownoDefaults().choice(use)
            assertEquals(SoundProfile().selecting(use, expected), read)
            assertTrue(AvailableSounds().contains(read.choice(use)))
            assertEquals(read, roundTrip(read))
        }
    }

    @Test fun `existing public choices keep every field in v1 and v2 preferences`() = runBlocking {
        val v1 = alternativeSounds
        val v2 = alternativeSounds.copy(preparation = SoundChoice.CROWNO_WHISTLE)
        for (profile in listOf(v1, v2, SoundProfile(), crownoDefaults())) assertEquals(profile, roundTrip(profile))
        for (choice in SoundChoice.entries.filter { it.id.startsWith("own.") }) {
            for (use in choice.uses) assertEquals(choice, SoundChoice.readCompatible(choice.id, use))
        }
    }

    @Test fun `reading legacy datastore does not overwrite bytes and explicit save is idempotent`() = runBlocking {
        val file = directory.resolve("sounds.bin").toFile()
        val bytes = preferenceBytes(listOf("local.btp.bell1.v1", "local.btp.bell3.v1", "local.btp.buzzer.v1",
            "local.btp.short.v1", "local.btp.warning.v1", "local.btp.short.v1"))
        file.writeBytes(bytes)
        var store = DataStoreSoundPreferences.create(file)
        try {
            assertEquals(crownoDefaults(), store.read()); assertArrayEquals(bytes, file.readBytes())
            store.write(store.read())
        } finally { store.close() }
        val saved = file.readBytes()
        store = DataStoreSoundPreferences.create(file)
        try { assertEquals(crownoDefaults(), store.read()); assertArrayEquals(saved, file.readBytes()) }
        finally { store.close() }
    }

    @ParameterizedTest @ValueSource(ints = [3, 4])
    fun `old checkpoint migrates sounds only and resumes without replaying consumed warnings`(version: Int) = runBlocking {
        val config = TrainingConfig(15, 15, 15, 2)
        var now = 0L; val engine = TrainingEngine(config, { now })
        engine.start(); now = 5000; engine.poll(); engine.pause()
        val profile = if (version == 4) crownoDefaults() else SoundProfile(
            SoundChoice.CROWNO_BELL_ONE, SoundChoice.CROWNO_BELL_THREE, SoundChoice.CROWNO_BUZZER)
        val original = StoredTraining(config, .7f, SavedPause("migration", engine.pausedCheckpoint()),
            RoutineReference("00000000-0000-0000-0000-000000000010", "Rutina conservada", 3), profile)
        val encoded = ByteArrayOutputStream(); TrainingSerializer.writeTo(original, encoded)
        var body = encoded.toByteArray().dropLast(8).toByteArray()
        // Replace complete writeUTF tokens, including length, then rebuild the real CRC.
        val oldIds = mapOf("crowno.bell1.v1" to "local.btp.bell1.v1", "crowno.bell3.v1" to "local.btp.bell3.v1",
            "crowno.buzzer.v1" to "local.btp.buzzer.v1", "crowno.whistle.v1" to "local.btp.short.v1",
            "crowno.warning.v1" to "local.btp.warning.v1")
        fun utf(s: String) = ByteArrayOutputStream().also { DataOutputStream(it).writeUTF(s) }.toByteArray()
        for ((newId, oldId) in oldIds) {
            val token = utf(newId)
            while (true) {
                val at = (0..body.size-token.size).firstOrNull { body.copyOfRange(it,it+token.size).contentEquals(token) } ?: break
                body = body.copyOfRange(0, at) + utf(oldId) + body.copyOfRange(at+token.size, body.size)
            }
        }
        val recovered = TrainingSerializer.readFrom(ByteArrayInputStream(crc(body)))
        assertEquals(original, recovered)
        val store = MemoryStore(recovered); val clock = FakeClock(0); val output = FakeOutput()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(clock, store, CueAudioPlayer(output, clock), scope, false,
            nextSounds = { error("Recovery must retain its own profile") })
        try {
            assertEquals(SessionStatus.PAUSED, controller.initialize().training?.status)
            assertEquals(10000L, controller.state.value.training?.remainingMillis)
            assertTrue(output.plays.isEmpty()); assertEquals(original, store.read())
            controller.execute(SessionCommand.Resume); controller.tick(); assertTrue(output.plays.isEmpty())
            clock.now = 7000; controller.tick(); controller.tick()
            assertEquals(listOf(profile.countdown.clip), output.plays.map { it.first })
            assertEquals(original.config, store.read().config); assertEquals(original.routine, store.read().routine)
        } finally { controller.close(); scope.cancel() }
    }

    @Test fun `historical v1 and v2 sessions retain original WAV defaults`() = runBlocking {
        for (routine in listOf(null, RoutineReference("00000000-0000-0000-0000-000000000011", "Anterior", 1))) {
            val old = StoredTraining(routine = routine)
            val bytes = ByteArrayOutputStream(); TrainingSerializer.writeTo(old, bytes)
            assertEquals(old, TrainingSerializer.readFrom(ByteArrayInputStream(bytes.toByteArray())))
            assertEquals(SoundProfile(), old.sounds)
            assertNotEquals(crownoDefaults(), old.sounds)
        }
    }
}
