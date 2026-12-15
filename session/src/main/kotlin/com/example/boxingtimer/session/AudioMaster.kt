package com.example.boxingtimer.session

import androidx.datastore.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.*
import java.util.zip.CRC32

/** Un único bloqueo serializa permitir/reproducir/silenciar. No conoce sesión ni motor. */
class AudioGate {
    private var enabled = false // Carga pendiente: no permitir audio.
    private val stops = mutableListOf<() -> Unit>()
    @Synchronized fun registerStop(stop: () -> Unit) { stops += stop }
    @Synchronized fun enabled() = enabled
    @Synchronized fun <T> guarded(muted: T, action: () -> T): T = if (enabled) action() else muted
    @Synchronized fun setEnabled(value: Boolean) {
        enabled = value
        if (!value) stops.forEach { it() }
    }
}

class GatedSampleOutput(private val output: SampleOutput, private val gate: AudioGate) : SampleOutput by output {
    init { gate.registerStop { output.stopAndAbandonFocus() } }
    override fun requestFocus(epoch: AudioEpoch) = gate.guarded(false) { output.requestFocus(epoch) }
    override fun play(clip: SoundClip, volume: Float) = gate.guarded(false) { output.play(clip, volume) }
    override fun attempt(epoch: AudioEpoch, clip: SoundClip, volume: Float, current: () -> Boolean) =
        gate.guarded(AudioResult.MUTED) { output.attempt(epoch, clip, volume, current) }
}

class GatedPreviewOutput(private val output: PreviewOutput, private val gate: AudioGate) : PreviewOutput {
    init { gate.registerStop { output.stop() } }
    override fun prepare(clip: SoundClip, volume: Float, ready: () -> Unit, ended: () -> Unit, failed: () -> Unit) {
        gate.guarded(Unit) { output.prepare(clip, volume, ready, ended, failed) }
    }
    override fun play() = gate.guarded(false) { output.play() }
    override fun stop() { synchronized(gate) { output.stop() } }
}

interface AudioMasterStore {
    suspend fun read(): Boolean
    suspend fun write(enabled: Boolean)
}
object AudioMasterSerializer : Serializer<Boolean> {
    override val defaultValue = true
    override suspend fun readFrom(input: InputStream): Boolean {
        val buffer = ByteArrayOutputStream()
        while (buffer.size() < 18) {
            val value = input.read(); if (value == -1) break
            buffer.write(value)
        }
        val bytes = buffer.toByteArray()
        try {
            require(bytes.size == 17)
            val body = bytes.copyOfRange(0, 9)
            val r = DataInputStream(ByteArrayInputStream(bytes))
            require(r.readInt() == 0x4352414d && r.readInt() == 1)
            val v = r.readUnsignedByte(); require(v in 0..1)
            require(r.readLong() == CRC32().apply { update(body) }.value)
            return v == 1
        } catch (e: IllegalArgumentException) { throw CorruptionException("Ajuste de audio dañado; no se sobrescribió", e) }
    }
    override suspend fun writeTo(t: Boolean, output: OutputStream) {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).apply { writeInt(0x4352414d); writeInt(1); writeBoolean(t) }
        val body = buffer.toByteArray(); output.write(body)
        DataOutputStream(output).apply { writeLong(CRC32().apply { update(body) }.value); flush() }
    }
}
class DataStoreAudioMaster private constructor(private val data: DataStore<Boolean>, private val job: Job) : AudioMasterStore {
    override suspend fun read() = data.data.first()
    override suspend fun write(enabled: Boolean) { data.updateData { enabled } }
    suspend fun close() = job.cancelAndJoin()
    companion object {
        fun create(file: File): DataStoreAudioMaster {
            val job = SupervisorJob()
            return DataStoreAudioMaster(DataStoreFactory.create(AudioMasterSerializer,
                scope = CoroutineScope(Dispatchers.IO + job), produceFile = { file }), job)
        }
    }
}

data class AudioMasterState(val loaded: Boolean = false, val enabled: Boolean = false,
    val busy: Boolean = false, val error: String? = null)
class AudioMaster(private val store: AudioMasterStore, private val gate: AudioGate,
    private val stopPreview: () -> Unit = {}) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(AudioMasterState())
    val state = mutable.asStateFlow()
    suspend fun load() = mutex.withLock {
        if (state.value.loaded) return@withLock
        mutable.value = state.value.copy(busy = true, error = null)
        try {
            val enabled = store.read(); gate.setEnabled(enabled)
            mutable.value = AudioMasterState(loaded = true, enabled = enabled)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            gate.setEnabled(false); stopPreview()
            mutable.value = AudioMasterState(error = "No se pudo leer el ajuste de audio. Los sonidos siguen desactivados: ${e.message}")
        } finally { mutable.value = state.value.copy(busy = false) }
    }
    suspend fun setEnabled(value: Boolean) = mutex.withLock {
        if (!state.value.loaded) return@withLock
        mutable.value = state.value.copy(busy = true, error = null)
        // La vista previa se detiene fuera del bloqueo de la compuerta: evita invertir locks.
        if (!value) { gate.setEnabled(false); stopPreview(); mutable.value = state.value.copy(enabled = false) }
        try {
            store.write(value)
            gate.setEnabled(value)
            mutable.value = state.value.copy(enabled = value)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutable.value = state.value.copy(error = "No se guardó el ajuste de audio: ${e.message}. El estado al volver a abrir puede ser diferente.")
        } finally { mutable.value = state.value.copy(busy = false) }
    }
}
