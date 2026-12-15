package com.example.boxingtimer.session

import androidx.datastore.core.CorruptionException
import kotlinx.coroutines.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.*
import java.nio.file.Path
import java.util.zip.CRC32

internal val alternativeSounds = SoundProfile(SoundChoice.DESCENDING, SoundChoice.ASCENDING, SoundChoice.HIGH)
internal class MemorySounds(var profile: SoundProfile = SoundProfile()) : SoundPreferences {
    var failed = false
    var writes = 0
    override suspend fun read(): SoundProfile { if (failed) throw IOException("lectura"); return profile }
    override suspend fun write(profile: SoundProfile) { if (failed) throw IOException("escritura"); this.profile = profile; writes++ }
}

class SoundCatalogTest {
    @TempDir lateinit var directory: Path

    @Test fun `stable identifiers are unique and round trip without Android resource ids`() {
        assertEquals(11, SoundChoice.entries.map { it.id }.distinct().size)
        assertEquals(6, SoundChoice.entries.count { it.id.startsWith("own.") })
        SoundChoice.entries.forEach { assertEquals(it, SoundChoice.fromId(it.id)) }
        assertEquals("own.high.v1", SoundProfile().round.id)
        assertThrows<IllegalArgumentException> { SoundChoice.fromId("unknown") }
    }
    @Test fun `public transitions retain three WAV choices and include five CROWNO MP3 choices`() {
        for (use in listOf(SoundUse.ROUND, SoundUse.REST, SoundUse.FINISH)) {
            assertEquals(setOf(SoundChoice.HIGH, SoundChoice.DESCENDING, SoundChoice.ASCENDING), SoundChoice.options(use).filter { it.id.startsWith("own.") }.toSet())
            assertEquals(8, SoundChoice.options(use).size)
            assertTrue(SoundChoice.options(use).all { it.clip.durationMillis <= 3327 })
        }
        assertEquals(listOf(SoundClip.ROUND, SoundClip.REST, SoundClip.FINISH),
            listOf(SoundProfile().round.clip, SoundProfile().rest.clip, SoundProfile().finish.clip))
    }
    @Test fun `preparation warning and countdown retain old clips alongside compatible CROWNO choices`() {
        for (use in listOf(SoundUse.PREPARATION, SoundUse.WARNING, SoundUse.COUNTDOWN)) {
            assertEquals(setOf(SoundProfile().choice(use), crownoDefaults().choice(use)), SoundChoice.options(use).toSet())
            assertThrows<IllegalArgumentException> { SoundProfile().selecting(use, SoundChoice.HIGH) }
        }
        assertThrows<IllegalArgumentException> { SoundProfile(round = SoundChoice.TRIPLE).validate() }
    }
    @Test fun `preferences survive real datastore recreation and missing file supplies defaults`() = runBlocking {
        val file = directory.resolve("sounds.bin").toFile()
        var store = DataStoreSoundPreferences.create(file)
        try { assertEquals(crownoDefaults(), store.read()); store.write(alternativeSounds) } finally { store.close() }
        store = DataStoreSoundPreferences.create(file)
        try { assertEquals(alternativeSounds, store.read()) } finally { store.close() }
    }
    @Test fun `crc tampering truncation trailing bytes and oversized inputs are rejected`() = runBlocking {
        val out = ByteArrayOutputStream(); SoundPreferencesSerializer.writeTo(alternativeSounds, out)
        val valid = out.toByteArray()
        for (bytes in listOf(valid.copyOf().also { it[12] = (it[12].toInt() xor 1).toByte() }, valid.copyOf(12), valid + 1.toByte(), ByteArray(513))) {
            assertThrows<CorruptionException> { SoundPreferencesSerializer.readFrom(ByteArrayInputStream(bytes)) }
        }
    }
    @Test fun `unknown stable id with valid crc falls back only for its event`() = runBlocking {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply { writeInt(0x42545350); writeInt(1); writeUTF("unknown"); writeUTF(SoundChoice.DESCENDING.id); writeUTF(SoundChoice.ASCENDING.id) }
        val body = bytes.toByteArray()
        DataOutputStream(bytes).writeLong(CRC32().apply { update(body) }.value)
        assertEquals(SoundProfile(), SoundPreferencesSerializer.readFrom(ByteArrayInputStream(bytes.toByteArray())))
    }
    @Test fun `read failure is not reclassified as corrupt content`() = runBlocking {
        val input = object : InputStream() { override fun read(): Int = throw IOException("disco") }
        val error = assertThrows<IOException> { SoundPreferencesSerializer.readFrom(input) }
        assertFalse(error is CorruptionException)
    }
    @Test fun `selection persists independently and defaults restore all three choices`() = runBlocking {
        val store = MemorySounds(); val p = SoundsPresenter(store)
        p.load(); p.select(SoundUse.ROUND, SoundChoice.DESCENDING)
        assertEquals(SoundChoice.DESCENDING, store.profile.round)
        assertEquals(store.profile, p.state.value.profile)
        p.defaults(); assertEquals(crownoDefaults(), store.profile)
        assertEquals(2, store.writes)
    }
    @Test fun `failed write keeps previous selection and actionable error`() = runBlocking {
        val store = MemorySounds(); val p = SoundsPresenter(store); p.load(); store.failed = true
        p.select(SoundUse.ROUND, SoundChoice.ASCENDING)
        assertEquals(SoundProfile(), p.state.value.profile); assertEquals(0, store.writes)
        assertNotNull(p.state.value.error); assertFalse(p.state.value.busy)
    }
    @Test fun `failed load disables saving until successful retry`() = runBlocking {
        val store = MemorySounds(alternativeSounds).apply { failed = true }; val p = SoundsPresenter(store)
        p.load(); p.defaults(); assertTrue(p.state.value.loading); assertEquals(0, store.writes)
        store.failed = false; p.load(); assertEquals(alternativeSounds, p.state.value.profile)
        assertFalse(p.state.value.loading); assertNull(p.state.value.error)
    }
    @Test fun `incompatible choice is refused without writing`() = runBlocking {
        val store = MemorySounds(); val p = SoundsPresenter(store); p.load()
        p.select(SoundUse.FINISH, SoundChoice.SINGLE)
        assertNotNull(p.state.value.error); assertEquals(0, store.writes)
    }
    @Test fun `concurrent selections cannot overwrite an in-flight persistence transaction`() = runBlocking {
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val store = object : SoundPreferences {
            var profile = SoundProfile(); var writes = 0
            override suspend fun read() = profile
            override suspend fun write(profile: SoundProfile) { entered.complete(Unit); release.await(); this.profile = profile; writes++ }
        }
        val p = SoundsPresenter(store); p.load()
        val first = launch { p.select(SoundUse.ROUND, SoundChoice.DESCENDING) }
        entered.await(); p.defaults(); p.select(SoundUse.FINISH, SoundChoice.HIGH)
        release.complete(Unit); first.join()
        assertEquals(1, store.writes); assertEquals(SoundChoice.DESCENDING, store.profile.round)
        assertEquals(SoundChoice.ASCENDING, store.profile.finish)
    }
}
