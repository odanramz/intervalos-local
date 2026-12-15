package com.example.boxingtimer.session

import androidx.datastore.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.*
import java.util.zip.CRC32

interface SoundPreferences {
    suspend fun read(): SoundProfile
    suspend fun write(profile: SoundProfile)
}

class DataStoreSoundPreferences private constructor(private val data: DataStore<SoundProfile>, private val job: Job) : SoundPreferences {
    override suspend fun read() = data.data.first()
    override suspend fun write(profile: SoundProfile) { profile.validate(); data.updateData { profile } }
    suspend fun close() = job.cancelAndJoin()
    companion object {
        fun create(file: File): DataStoreSoundPreferences {
            val job = SupervisorJob()
            return DataStoreSoundPreferences(DataStoreFactory.create(SoundPreferencesSerializer,
                scope = CoroutineScope(Dispatchers.IO + job), produceFile = { file }), job)
        }
    }
}

internal fun DataOutputStream.writeSounds(profile: SoundProfile, extended: Boolean = false) {
    writeUTF(profile.round.id); writeUTF(profile.rest.id); writeUTF(profile.finish.id)
    if (extended) { writeUTF(profile.preparation.id); writeUTF(profile.warning.id); writeUTF(profile.countdown.id) }
}
internal fun DataInputStream.readSounds(extended: Boolean = false) = SoundProfile(
    SoundChoice.readCompatible(readUTF(), SoundUse.ROUND),
    SoundChoice.readCompatible(readUTF(), SoundUse.REST),
    SoundChoice.readCompatible(readUTF(), SoundUse.FINISH),
    if (extended) SoundChoice.readCompatible(readUTF(), SoundUse.PREPARATION) else SoundChoice.PREPARATION,
    if (extended) SoundChoice.readCompatible(readUTF(), SoundUse.WARNING) else SoundChoice.TRIPLE,
    if (extended) SoundChoice.readCompatible(readUTF(), SoundUse.COUNTDOWN) else SoundChoice.SINGLE,
).also { it.validate() }

object SoundPreferencesSerializer : Serializer<SoundProfile> {
    override val defaultValue = crownoDefaults()
    override suspend fun readFrom(input: InputStream): SoundProfile {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(128)
        while (bytes.size() <= 512) {
            val count = input.read(buffer)
            if (count < 0) break
            bytes.write(buffer, 0, count)
        }
        val all = bytes.toByteArray()
        try {
            require(all.size in 16..512)
            val payload = all.copyOfRange(0, all.size - 8)
            val crc = DataInputStream(ByteArrayInputStream(all, all.size - 8, 8)).readLong()
            require(CRC32().apply { update(payload) }.value == crc)
            val data = DataInputStream(ByteArrayInputStream(payload))
            require(data.readInt() == 0x42545350)
            val version = data.readInt(); require(version in 1..2)
            return data.readSounds(version == 2).also { require(data.available() == 0) }
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("Preferencias de sonido incompatibles; no se sobrescribieron", e)
        } catch (e: EOFException) {
            throw CorruptionException("Preferencias de sonido incompletas", e)
        } catch (e: UTFDataFormatException) {
            throw CorruptionException("Preferencias de sonido dañadas", e)
        }
    }
    override suspend fun writeTo(t: SoundProfile, output: OutputStream) {
        t.validate()
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply { writeInt(0x42545350); writeInt(if (t.extended) 2 else 1); writeSounds(t, t.extended); flush() }
        val payload = bytes.toByteArray()
        output.write(payload)
        DataOutputStream(output).apply { writeLong(CRC32().apply { update(payload) }.value); flush() }
    }
}
