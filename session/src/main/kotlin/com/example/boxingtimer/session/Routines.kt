package com.example.boxingtimer.session

import androidx.datastore.core.*
import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.*
import java.util.UUID
import java.util.zip.CRC32

/** Copia inmutable de la identidad aplicada; nunca consulta el catálogo al reanudar. */
data class RoutineReference(val id: String, val name: String, val revision: Long) {
    fun validate() {
        require(runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)) { "Identificador de rutina inválido" }
        validateRoutineName(name)
        require(revision > 0) { "Revisión de rutina inválida" }
    }
}
fun validateRoutineName(name: String) {
    require(name == name.trim() && name.length in 1..60 && name.none { it.isISOControl() }) {
        "El nombre debe tener entre 1 y 60 caracteres, sin espacios exteriores ni caracteres de control"
    }
}
fun validateRoutineConfig(config: TrainingConfig) {
    // TrainingConfig/PhaseAlerts ya validan rangos. Un aviso que no cabe se omite
    // en el motor; no se cambia ni se normaliza la configuración guardada.
    require(config.preparationSeconds in 0..86400 && config.roundSeconds in 1..86400 && config.restSeconds in 0..86400)
}
/** Borrador validable antes de construir los tipos estrictos del motor. */
data class RoutineDraft(val name: String, val preparationSeconds: Int = 15, val roundSeconds: Int = 180,
    val restSeconds: Int = 60, val rounds: Int? = 3,
    val preparationAlerts: PhaseAlerts = PhaseAlerts(), val roundAlerts: PhaseAlerts = PhaseAlerts(),
    val restAlerts: PhaseAlerts = PhaseAlerts(), val finishSoundEnabled: Boolean = true) {
    fun config(): TrainingConfig {
        validateRoutineName(name.trim())
        require(preparationSeconds in 0..86400) { "La preparación debe estar entre 0 y 86400 segundos" }
        require(roundSeconds in 1..86400) { "El round debe estar entre 1 y 86400 segundos" }
        require(restSeconds in 0..86400) { "El descanso debe estar entre 0 y 86400 segundos" }
        require(rounds == null || rounds in 1..9999) { "Indica entre 1 y 9999 rounds, o Sin límite" }
        return TrainingConfig(preparationSeconds, roundSeconds, restSeconds, rounds,
            preparationAlerts, roundAlerts, restAlerts, finishSoundEnabled).also(::validateRoutineConfig)
    }
}
data class Routine(val reference: RoutineReference, val config: TrainingConfig) {
    fun validate() { reference.validate(); validateRoutineConfig(config) }
}
data class RoutineCatalog(val routines: List<Routine> = emptyList()) {
    fun validate() {
        require(routines.size <= 200) { "El catálogo admite hasta 200 rutinas" }
        require(routines.map { it.reference.id }.distinct().size == routines.size) { "Hay identificadores duplicados" }
        routines.forEach { it.validate() }
    }
}

class RoutineRepository private constructor(private val store: DataStore<RoutineCatalog>, private val job: Job) {
    /** Flow conserva errores de lectura; nunca convierte corrupción en lista vacía. */
    val catalog: Flow<RoutineCatalog> = store.data
    suspend fun list(): List<Routine> = store.data.first().routines.toList()
    suspend fun create(draft: RoutineDraft): Routine {
        val item = Routine(RoutineReference(UUID.randomUUID().toString(), draft.name.trim(), 1), draft.config())
        store.updateData { old -> RoutineCatalog(old.routines + item).also { it.validate() } }
        return item
    }
    suspend fun edit(id: String, expectedRevision: Long, draft: RoutineDraft): Routine {
        val config = draft.config()
        var result: Routine? = null
        store.updateData { old ->
            val current = old.find(id, expectedRevision)
            require(current.reference.revision < Long.MAX_VALUE) { "Se agotaron las revisiones; duplica la rutina" }
            val changed = Routine(current.reference.copy(name = draft.name.trim(), revision = expectedRevision + 1), config)
            result = changed
            RoutineCatalog(old.routines.map { if (it.reference.id == id) changed else it }).also { it.validate() }
        }
        return result!!
    }
    suspend fun duplicate(id: String, expectedRevision: Long, name: String): Routine {
        validateRoutineName(name.trim())
        var result: Routine? = null
        store.updateData { old ->
            val current = old.find(id, expectedRevision)
            val copy = Routine(RoutineReference(UUID.randomUUID().toString(), name.trim(), 1), current.config.copy())
            result = copy
            RoutineCatalog(old.routines + copy).also { it.validate() }
        }
        return result!!
    }
    /** La UI deberá pedir confirmación; revisión obligatoria evita eliminar una edición nueva. */
    suspend fun delete(id: String, expectedRevision: Long) {
        store.updateData { old -> old.find(id, expectedRevision); RoutineCatalog(old.routines.filterNot { it.reference.id == id }) }
    }
    suspend fun use(id: String, expectedRevision: Long, controller: SessionController): CommandOutcome {
        val copy = store.data.first().find(id, expectedRevision)
        return controller.execute(SessionCommand.SelectRoutine(copy))
    }
    suspend fun close() = job.cancelAndJoin()
    companion object {
        fun create(file: File): RoutineRepository {
            val job = SupervisorJob()
            return RoutineRepository(DataStoreFactory.create(serializer = RoutineCatalogSerializer,
                scope = CoroutineScope(Dispatchers.IO + job), produceFile = { file }), job)
        }
    }
}
private fun RoutineCatalog.find(id: String, revision: Long): Routine {
    val current = routines.find { it.reference.id == id } ?: error("La rutina ya no existe")
    check(current.reference.revision == revision) { "La rutina cambió; vuelve a cargarla antes de guardar, eliminar o usar" }
    return current
}

/** Catálogo nuevo, separado del formato de sesión. CRC detecta daños, no cifra datos. */
object RoutineCatalogSerializer : Serializer<RoutineCatalog> {
    override val defaultValue = RoutineCatalog()
    override suspend fun writeTo(t: RoutineCatalog, output: OutputStream) {
        t.validate()
        val bytes = ByteArrayOutputStream()
        val data = DataOutputStream(bytes)
        data.writeInt(0x42545243); data.writeInt(1); data.writeInt(t.routines.size)
        for (routine in t.routines) {
            data.writeUTF(routine.reference.id); data.writeUTF(routine.reference.name); data.writeLong(routine.reference.revision)
            val config = ByteArrayOutputStream()
            TrainingSerializer.writeTo(StoredTraining(routine.config), config)
            data.writeInt(config.size()); data.write(config.toByteArray())
        }
        data.flush()
        val payload = bytes.toByteArray()
        require(payload.size + 8 <= 262144) { "Catálogo demasiado grande" }
        output.write(payload)
        DataOutputStream(output).apply { writeLong(CRC32().apply { update(payload) }.value); flush() }
    }
    override suspend fun readFrom(input: InputStream): RoutineCatalog {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(4096)
        while (true) {
            val count = input.read(chunk)
            if (count < 0) break
            buffer.write(chunk, 0, count)
            if (buffer.size() > 262144) throw CorruptionException("Catálogo demasiado grande")
        }
        val bytes = buffer.toByteArray()
        try {
            require(bytes.size in 20..262144)
            val payload = bytes.copyOfRange(0, bytes.size - 8)
            require(DataInputStream(ByteArrayInputStream(bytes, bytes.size - 8, 8)).readLong() == CRC32().apply { update(payload) }.value)
            val data = DataInputStream(ByteArrayInputStream(payload))
            require(data.readInt() == 0x42545243 && data.readInt() == 1)
            val count = data.readInt(); require(count in 0..200)
            val items = ArrayList<Routine>()
            repeat(count) {
                val ref = RoutineReference(data.readUTF(), data.readUTF(), data.readLong())
                val size = data.readInt(); require(size in 16..4096)
                val configBytes = ByteArray(size); data.readFully(configBytes)
                val stored = TrainingSerializer.readFrom(ByteArrayInputStream(configBytes))
                require(stored.pause == null && stored.routine == null)
                items.add(Routine(ref, stored.config))
            }
            require(data.available() == 0)
            return RoutineCatalog(items.toList()).also { it.validate() }
        } catch (e: IllegalArgumentException) { throw CorruptionException("Catálogo inválido o incompatible; no se sobrescribió", e)
        } catch (e: EOFException) { throw CorruptionException("Catálogo incompleto; no se sobrescribió", e)
        } catch (e: UTFDataFormatException) { throw CorruptionException("Nombre ilegible en el catálogo", e) }
    }
}

