package com.example.boxingtimer.session

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.*
import java.util.zip.CRC32

data class SavedPause(val identity: String, val checkpoint: PausedCheckpoint)
data class StoredTraining(
    val config: TrainingConfig = TrainingConfig(),
    val volume: Float = 0.7f,
    val pause: SavedPause? = null,
    val routine: RoutineReference? = null,
    val sounds: SoundProfile = SoundProfile(),
) {
    fun validate() {
        routine?.validate()
        sounds.validate()
        require(volume.isFinite() && volume in 0f..1f)
        pause?.let {
            require(it.identity.length in 1..80)
            require(it.checkpoint.config == config)
            TrainingEngine.restorePaused(it.checkpoint, MonotonicClock { 0 })
        }
    }
}

interface SessionStore {
    suspend fun read(): StoredTraining
    suspend fun write(value: StoredTraining)
}

/** Una sola instancia por archivo, propiedad del contenedor de aplicación. */
class DataStoreSessionStore private constructor(
    private val dataStore: DataStore<StoredTraining>,
    private val job: Job,
) : SessionStore {
    override suspend fun read(): StoredTraining = dataStore.data.first()
    override suspend fun write(value: StoredTraining) {
        value.validate()
        dataStore.updateData { value }
    }
    suspend fun close() = job.cancelAndJoin()

    companion object {
        fun create(file: File): DataStoreSessionStore {
            val job = SupervisorJob()
            val dataStore = DataStoreFactory.create(
                serializer = TrainingSerializer,
                scope = CoroutineScope(Dispatchers.IO + job),
                produceFile = { file },
            )
            return DataStoreSessionStore(dataStore, job)
        }
    }
}

/** Formato binario propio, versionado y acotado; evita añadir plugins de serialización. */
object TrainingSerializer : Serializer<StoredTraining> {
    override val defaultValue = StoredTraining()
    private const val MAGIC = 0x42545832
    private const val VERSION = 1

    override suspend fun readFrom(input: InputStream): StoredTraining {
        // No se ocultan errores físicos de lectura como si fueran corrupción del contenido.
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(512)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            bytes.write(buffer, 0, count)
            if (bytes.size() > 4096) throw CorruptionException("Sesión guardada demasiado grande")
        }
        try {
            val all = bytes.toByteArray()
            require(all.size >= 16)
            val payload = all.copyOfRange(0, all.size - 8)
            val expected = DataInputStream(ByteArrayInputStream(all, all.size - 8, 8)).readLong()
            require(CRC32().apply { update(payload) }.value == expected)
            val data = DataInputStream(ByteArrayInputStream(payload))
            require(data.readInt() == MAGIC)
            val version = data.readInt(); require(version in 1..4)
            val config = data.readConfig()
            val volume = data.readFloat()
            val pause = if (data.readBoolean()) {
                val identity = data.readUTF()
                val checkpoint = PausedCheckpoint(config, data.readLong(), data.readLong(), data.readLong(),
                    Phase.valueOf(data.readUTF()), data.readLong(), data.readLong(), data.readLong())
                SavedPause(identity, checkpoint)
            } else null
            val hasRoutine = version == 2 || (version >= 3 && data.readBoolean())
            val routine = if (hasRoutine) RoutineReference(data.readUTF(), data.readUTF(), data.readLong()) else null
            val sounds = if (version >= 3) data.readSounds(version == 4) else SoundProfile()
            require(data.available() == 0)
            return StoredTraining(config, volume, pause, routine, sounds).also { it.validate() }
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("Sesión incompatible o dañada; no se sobrescribió", e)
        } catch (e: EOFException) {
            throw CorruptionException("Sesión incompleta; no se sobrescribió", e)
        } catch (e: UTFDataFormatException) {
            throw CorruptionException("Texto de sesión dañado; no se sobrescribió", e)
        }
    }

    override suspend fun writeTo(t: StoredTraining, output: OutputStream) {
        t.validate()
        val bytes = ByteArrayOutputStream()
        val data = DataOutputStream(bytes)
        data.writeInt(MAGIC)
        // El catálogo sigue escribiendo exactamente v1; los defaults conservan v1/v2.
        val version = if (t.sounds.extended) 4 else if (t.sounds != SoundProfile()) 3 else if (t.routine == null) VERSION else 2
        data.writeInt(version)
        data.writeConfig(t.config)
        data.writeFloat(t.volume)
        data.writeBoolean(t.pause != null)
        t.pause?.let {
            data.writeUTF(it.identity)
            with(it.checkpoint) {
                data.writeLong(sessionId)
                data.writeLong(activeElapsedMillis)
                data.writeLong(consumedThroughMillis)
                data.writeUTF(phase.name)
                data.writeLong(round)
                data.writeLong(remainingMillis)
                data.writeLong(cueGraceMillis)
            }
        }
        if (version >= 3) data.writeBoolean(t.routine != null)
        t.routine?.let { data.writeUTF(it.id); data.writeUTF(it.name); data.writeLong(it.revision) }
        if (version >= 3) data.writeSounds(t.sounds, version == 4)
        data.flush()
        val payload = bytes.toByteArray()
        output.write(payload)
        DataOutputStream(output).apply {
            writeLong(CRC32().apply { update(payload) }.value)
            flush() // DataStore es dueño del stream: nunca cerrarlo aquí.
        }
    }

    private fun DataInputStream.readAlerts() = PhaseAlerts(readBoolean(), readInt(), readBoolean(), readBoolean())
    private fun DataOutputStream.writeAlerts(a: PhaseAlerts) {
        writeBoolean(a.warningEnabled); writeInt(a.warningSeconds)
        writeBoolean(a.countdownEnabled); writeBoolean(a.transitionEnabled)
    }
    private fun DataInputStream.readConfig() = TrainingConfig(
        readInt(), readInt(), readInt(), readInt().let { if (it == -1) null else it },
        readAlerts(), readAlerts(), readAlerts(), readBoolean(),
    )
    private fun DataOutputStream.writeConfig(c: TrainingConfig) {
        writeInt(c.preparationSeconds); writeInt(c.roundSeconds); writeInt(c.restSeconds)
        writeInt(c.rounds ?: -1)
        writeAlerts(c.preparationAlerts); writeAlerts(c.roundAlerts); writeAlerts(c.restAlerts)
        writeBoolean(c.finishSoundEnabled)
    }
}
