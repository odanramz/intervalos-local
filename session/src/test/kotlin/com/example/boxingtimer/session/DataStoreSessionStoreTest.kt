package com.example.boxingtimer.session

import androidx.datastore.core.CorruptionException
import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.assertThrows
import java.io.*
import java.nio.file.Path

class DataStoreSessionStoreTest {
    @TempDir lateinit var directory: Path
    private val config = TrainingConfig(15, 15, 15, null,
        roundAlerts = PhaseAlerts(warningSeconds = 7), restAlerts = PhaseAlerts(countdownEnabled = false))

    @Test fun `real datastore round trip preserves configuration and fractional paused session`() = runBlocking {
        var now = 0L
        val engine = TrainingEngine(config, { now })
        engine.start(); now = 35_123; engine.pause()
        val expected = StoredTraining(config, 0.25f, SavedPause("identidad", engine.pausedCheckpoint()))
        val file = directory.resolve("session.bin").toFile()
        var store = DataStoreSessionStore.create(file)
        try {
            assertEquals(StoredTraining(), store.read())
            store.write(expected)
            assertEquals(expected, store.read())
        } finally { store.close() }
        store = DataStoreSessionStore.create(file)
        try { assertEquals(expected, store.read()) } finally { store.close() }
    }

    @Test fun `recreated controller restores pause silently and continues next cue only`() = runBlocking {
        val file = directory.resolve("session.bin").toFile()
        val clock = FakeClock()
        var store = DataStoreSessionStore.create(file)
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var output = FakeOutput()
        var controller = SessionController(clock, store, CueAudioPlayer(output), scope, false)
        try {
            controller.execute(SessionCommand.Configure(TrainingConfig(15, 15, 15, 2)))
            controller.execute(SessionCommand.Start)
            clock.now += 5_000
            controller.tick()
            controller.execute(SessionCommand.Pause)
            assertEquals(SoundClip.WARNING, output.plays.last().first)
            controller.close()
            store.close(); scope.cancel()

            clock.now = 1 // Otro proceso/reinicio: no se guarda el origen del reloj.
            store = DataStoreSessionStore.create(file)
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            output = FakeOutput()
            controller = SessionController(clock, store, CueAudioPlayer(output), scope, false)
            val state = controller.initialize()
            assertEquals(SessionStatus.PAUSED, state.training?.status)
            assertEquals(10_000L, state.training?.remainingMillis)
            assertTrue(state.pauseSaved)
            assertTrue(output.plays.isEmpty())
            assertEquals(0, output.loads)
            controller.execute(SessionCommand.Resume)
            controller.tick()
            assertTrue(output.plays.isEmpty())
            clock.now += 7_000
            controller.tick()
            assertEquals(listOf(SoundClip.COUNTDOWN to 0.7f), output.plays)
        } finally { controller.close(); store.close(); scope.cancel() }
    }

    @Test fun `paused checkpoint is cleared before running so crash cannot restore obsolete pause`() = runBlocking {
        val file = directory.resolve("session.bin").toFile()
        val store = DataStoreSessionStore.create(file)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(FakeOutput()), scope, false)
        controller.execute(SessionCommand.Start)
        controller.execute(SessionCommand.Pause)
        controller.execute(SessionCommand.Resume)
        assertNull(store.read().pause)
        // Simula muerte sin cierre cooperativo del controlador: no genera una pausa nueva.
        scope.cancel(); store.close()
        val recreated = DataStoreSessionStore.create(file)
        try { assertNull(recreated.read().pause) } finally { recreated.close() }
    }

    @Test fun `stop remains stopped after reopening file`() = runBlocking {
        val file = directory.resolve("session.bin").toFile()
        val store = DataStoreSessionStore.create(file)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(FakeClock(), store, CueAudioPlayer(FakeOutput()), scope, false)
        controller.execute(SessionCommand.Start)
        controller.execute(SessionCommand.Pause)
        controller.execute(SessionCommand.Stop)
        controller.close(); store.close(); scope.cancel()
        val reopened = DataStoreSessionStore.create(file)
        try { assertNull(reopened.read().pause) } finally { reopened.close() }
    }

    @Test fun `corruption is reported without silently overwriting the file`() = runBlocking {
        val file = directory.resolve("session.bin").toFile()
        val original = byteArrayOf(1, 2, 3, 4, 5)
        file.writeBytes(original)
        val store = DataStoreSessionStore.create(file)
        try { assertThrows<CorruptionException> { store.read() } } finally { store.close() }
        assertArrayEquals(original, file.readBytes())
    }

    @Test fun `serializer detects changed and truncated bytes and enforces size limit`() = runBlocking {
        val output = ByteArrayOutputStream()
        TrainingSerializer.writeTo(StoredTraining(config), output)
        val bytes = output.toByteArray()
        val altered = bytes.copyOf().also { it[20] = (it[20].toInt() xor 1).toByte() }
        for (bad in listOf(altered, bytes.copyOf(10), ByteArray(5000))) {
            assertThrows<CorruptionException> { TrainingSerializer.readFrom(ByteArrayInputStream(bad)) }
        }
    }

    @Test fun `invalid persisted model cannot replace valid file`() = runBlocking {
        val file = directory.resolve("session.bin").toFile()
        val store = DataStoreSessionStore.create(file)
        try {
            val valid = StoredTraining(config, 0.4f)
            store.write(valid)
            assertThrows<IllegalArgumentException> { store.write(valid.copy(volume = Float.NaN)) }
            assertEquals(valid, store.read())
        } finally { store.close() }
    }

    @Test fun `serializer never closes output owned by datastore`() = runBlocking {
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() { closed = true; super.close() }
        }
        TrainingSerializer.writeTo(StoredTraining(), output)
        assertFalse(closed)
        assertEquals(StoredTraining(), TrainingSerializer.readFrom(ByteArrayInputStream(output.toByteArray())))
    }
}
