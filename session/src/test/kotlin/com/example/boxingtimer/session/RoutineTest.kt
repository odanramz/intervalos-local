package com.example.boxingtimer.session

import androidx.datastore.core.CorruptionException
import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.*
import java.nio.file.Path
import java.util.zip.CRC32

class RoutineTest {
    @TempDir lateinit var dir: Path
    private fun repo() = RoutineRepository.create(dir.resolve("catalog.bin").toFile())
    private fun draft(name: String = "Boxeo") = RoutineDraft(name, 15, 45, 15, 2)
    private suspend fun <T> using(block: suspend (RoutineRepository) -> T): T {
        val r = repo(); return try { block(r) } finally { r.close() }
    }
    @Test fun `create edit duplicate delete use stable identity and revisions`() = runBlocking { using { r ->
        val a = r.create(draft(" Boxeo "))
        assertEquals("Boxeo", a.reference.name); assertEquals(1L, a.reference.revision)
        val b = r.edit(a.reference.id, 1, draft("Trabajo"))
        assertEquals(a.reference.id, b.reference.id); assertEquals(2L, b.reference.revision)
        val c = r.duplicate(b.reference.id, 2, "Copia")
        assertNotEquals(b.reference.id, c.reference.id); assertEquals(b.config, c.config)
        r.delete(b.reference.id, 2)
        assertEquals(listOf(c), r.list())
    } }
    @Test fun `save persists config alerts identity and revision across reopen`() = runBlocking {
        val a = using { r -> r.create(draft().copy(roundAlerts = PhaseAlerts(false, 20, false, false))) }
        using { r -> assertEquals(listOf(a), r.list()) }
    }
    @Test fun `invalid inputs report Spanish errors`() {
        val invalid = listOf(draft(" "), draft("a\nb"), draft("a".repeat(61)), draft().copy(roundSeconds=0),
            draft().copy(preparationSeconds=-1), draft().copy(restSeconds=86401), draft().copy(rounds=0),
            draft().copy(rounds=10000), draft().copy(roundSeconds=86401))
        invalid.forEach { d -> assertThrows(IllegalArgumentException::class.java) { d.config() }.also { assertTrue(it.message!!.isNotBlank()) } }
    }
    @Test fun `zero omitted phases and infinite rounds remain safe`() = runBlocking { using { r ->
        val a = r.create(draft().copy(preparationSeconds=0, restSeconds=0, rounds=null, roundSeconds=86400))
        assertNull(a.config.totalMillis)
        assertEquals(86400, a.config.roundSeconds)
        assertEquals(1_727_827_200_000L, TrainingConfig(86400,86400,86400,9999).totalMillis)
    } }
    @Test fun `stale edits deletes and selections never overwrite newer data`() = runBlocking { using { r ->
        val a = r.create(draft()); r.edit(a.reference.id, 1, draft("Nuevo"))
        assertTrue(runCatching { r.edit(a.reference.id,1,draft("Viejo")) }.isFailure)
        assertTrue(runCatching { r.delete(a.reference.id,1) }.isFailure)
        val f=Fixture()
        try { assertTrue(runCatching { r.use(a.reference.id,1,f.controller) }.isFailure) } finally { f.close() }
        assertEquals("Nuevo", r.list().single().reference.name)
    } }
    @Test fun `two concurrent edits only accept one expected revision`() = runBlocking { using { r ->
        val a=r.create(draft())
        val results=coroutineScope { (1..2).map { async(Dispatchers.Default) { runCatching { r.edit(a.reference.id,1,draft("Editado $it")) }.isSuccess } }.awaitAll() }
        assertEquals(1,results.count { it }); assertEquals(2L,r.list().single().reference.revision)
    } }
    @Test fun `concurrent creates preserve every item`() = runBlocking { using { r ->
        coroutineScope { (1..12).map { async { r.create(draft("Rutina $it")) } }.awaitAll() }
        assertEquals(12,r.list().size); assertEquals(12,r.list().map { it.reference.id }.distinct().size)
    } }
    @Test fun `selection alone does not start and preserves current volume`() = runBlocking { using { r ->
        val a=r.create(draft()); val f=Fixture()
        try {
            f.controller.execute(SessionCommand.SetVolume(0.3f))
            assertTrue(r.use(a.reference.id,1,f.controller).accepted)
            assertNull(f.controller.state.value.training); assertTrue(f.output.plays.isEmpty())
            assertEquals(a.reference,f.controller.state.value.routine); assertEquals(0.3f,f.controller.state.value.volume)
            assertEquals(a.config,f.controller.state.value.config)
        } finally { f.close() }
    } }
    @Test fun `editing and deleting catalog never changes running or paused selection`() = runBlocking { using { r ->
        val a=r.create(draft()); val b=r.create(draft("Otro")); val f=Fixture()
        try {
            r.use(a.reference.id,1,f.controller); f.controller.execute(SessionCommand.Start)
            val snapshot=f.controller.state.value.training
            r.edit(a.reference.id,1,draft("Editada").copy(roundSeconds=90))
            assertFalse(r.use(b.reference.id,1,f.controller).accepted)
            assertEquals(snapshot,f.controller.state.value.training); assertEquals(a.config,f.controller.state.value.config)
            f.controller.execute(SessionCommand.Pause); r.delete(a.reference.id,2)
            assertFalse(r.use(b.reference.id,1,f.controller).accepted)
            assertEquals(a.reference,f.controller.state.value.routine)
            assertEquals(a.config,f.store.value.pause!!.checkpoint.config)
        } finally { f.close() }
    } }
    @Test fun `selection racing start never replaces a running configuration`() = runBlocking { using { r ->
        val a=r.create(draft().copy(roundSeconds=90)); val f=Fixture()
        try {
            coroutineScope { listOf(async { r.use(a.reference.id,1,f.controller) },async { f.controller.execute(SessionCommand.Start) }).awaitAll() }
            assertEquals(SessionStatus.RUNNING,f.controller.state.value.training!!.status)
            assertEquals(f.controller.state.value.config,f.store.value.config)
            assertTrue(f.controller.state.value.config == a.config || f.controller.state.value.config == TrainingConfig(15,15,15,2))
        } finally { f.close() }
    } }
    @Test fun `failed selection keeps previous configuration and reference`() = runBlocking { using { r ->
        val a=r.create(draft()); val f=Fixture()
        try { f.controller.initialize(); val before=f.controller.state.value.config; f.store.failWrites=true
            assertFalse(r.use(a.reference.id,1,f.controller).accepted)
            assertEquals(before,f.controller.state.value.config); assertNull(f.controller.state.value.routine)
        } finally { f.store.failWrites=false; f.close() }
    } }
    @Test fun `paused selection survives real persistence without old sounds`() = runBlocking { using { r ->
        val file=dir.resolve("session.bin").toFile(); val a=r.create(draft())
        val clock=FakeClock(); val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val store=DataStoreSessionStore.create(file)
        val controller=SessionController(clock,store,CueAudioPlayer(FakeOutput()),scope,false)
        r.use(a.reference.id,1,controller); controller.execute(SessionCommand.Start)
        clock.now+=5000; controller.tick(); controller.execute(SessionCommand.Pause)
        val before=controller.state.value.training
        controller.close(); store.close(); scope.cancel()
        r.edit(a.reference.id,1,draft("Distinta").copy(roundSeconds=60))
        val reopened=DataStoreSessionStore.create(file); val output=FakeOutput(); val newScope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val next=SessionController(FakeClock(),reopened,CueAudioPlayer(output),newScope,false)
        try { next.initialize(); assertEquals(before,next.state.value.training); assertEquals(a.reference,next.state.value.routine)
            assertEquals(a.config,next.state.value.config); assertTrue(output.plays.isEmpty())
            next.execute(SessionCommand.Resume); assertTrue(output.plays.isEmpty())
        } finally { next.close(); reopened.close(); newScope.cancel() }
    } }
    @Test fun `old version one pauses retain exact fields in every phase`() = runBlocking {
        for(time in listOf(0L,15000L,30000L)) {
            val f=Fixture()
            try { f.controller.execute(SessionCommand.Start); f.at(time); f.controller.execute(SessionCommand.Pause)
                val before=f.store.value
                val bytes=legacy(before)
                val restored=TrainingSerializer.readFrom(ByteArrayInputStream(bytes))
                assertEquals(before,restored); assertNull(restored.routine)
                assertArrayEquals(bytes,ByteArrayOutputStream().also { TrainingSerializer.writeTo(restored,it) }.toByteArray())
            } finally { f.close() }
        }
    }
    @Test fun `corrupt catalog is reported and left byte identical`() = runBlocking {
        val path=dir.resolve("catalog.bin").toFile(); val bytes=byteArrayOf(1,2,3,4); path.writeBytes(bytes)
        using { r -> assertTrue(runCatching { r.create(draft()) }.exceptionOrNull() is CorruptionException) }
        assertArrayEquals(bytes,path.readBytes())
    }
    @Test fun `unknown catalog and session versions rejected with valid CRC`() = runBlocking {
        val cat=ByteArrayOutputStream().also { RoutineCatalogSerializer.writeTo(RoutineCatalog(),it) }.toByteArray()
        cat[7]=99; checksum(cat)
        assertTrue(runCatching { RoutineCatalogSerializer.readFrom(ByteArrayInputStream(cat)) }.exceptionOrNull() is CorruptionException)
        val session=legacy(StoredTraining()); session[7]=99; checksum(session)
        assertTrue(runCatching { TrainingSerializer.readFrom(ByteArrayInputStream(session)) }.exceptionOrNull() is CorruptionException)
    }
    @Test fun `concurrent selections persist one complete revision without mixing fields`() = runBlocking { using { r ->
        val a=r.create(draft("Uno").copy(roundSeconds=70))
        val b=r.create(draft("Dos").copy(roundSeconds=90))
        val f=Fixture()
        try {
            coroutineScope { listOf(async { r.use(a.reference.id,1,f.controller) },async { r.use(b.reference.id,1,f.controller) }).awaitAll() }
            val selected = if (f.controller.state.value.routine == a.reference) a else b
            assertEquals(selected.reference,f.store.value.routine)
            assertEquals(selected.config,f.store.value.config)
            assertNull(f.controller.state.value.training)
        } finally { f.close() }
    } }
    @Test fun `catalog limit rejects create without changing durable bytes`() = runBlocking {
        val items=(1..200).map { Routine(RoutineReference(java.util.UUID.randomUUID().toString(),"Rutina $it",1),draft().config()) }
        val file=dir.resolve("catalog.bin").toFile()
        file.outputStream().use { RoutineCatalogSerializer.writeTo(RoutineCatalog(items),it) }
        val before=file.readBytes()
        using { r -> assertTrue(runCatching { r.create(draft()) }.isFailure); assertEquals(200,r.list().size) }
        assertArrayEquals(before,file.readBytes())
    }
    @Test fun `selected phase alerts are exact and cues remain deduplicated`() = runBlocking { using { r ->
        val a=r.create(draft().copy(preparationAlerts=PhaseAlerts(warningSeconds=12),
            roundAlerts=PhaseAlerts(false,10,false,false),restAlerts=PhaseAlerts(true,11,true,false)))
        val f=Fixture()
        try {
            r.use(a.reference.id,1,f.controller); f.controller.execute(SessionCommand.Start)
            f.at(3000); val count=f.output.plays.size
            repeat(5) { f.controller.tick() }
            assertEquals(count,f.output.plays.size)
            assertEquals(a.config,f.controller.state.value.config)
            assertEquals(SoundClip.WARNING,f.output.plays.last().first)
        } finally { f.close() }
    } }
    @Test fun `failed duplicate and deletion of missing routine preserve list`() = runBlocking { using { r ->
        val a=r.create(draft()); r.delete(a.reference.id,1)
        assertTrue(runCatching { r.duplicate(a.reference.id,1,"Copia") }.isFailure)
        assertTrue(runCatching { r.delete(a.reference.id,1) }.isFailure)
        assertTrue(r.list().isEmpty())
    } }
    private fun checksum(bytes: ByteArray) { val crc=CRC32().apply { update(bytes,0,bytes.size-8) }.value
        val tail=ByteArrayOutputStream(); DataOutputStream(tail).writeLong(crc); tail.toByteArray().copyInto(bytes,bytes.size-8) }
    /** Escribe el contrato v1 independiente del serializer de producción nuevo. */
    private fun legacy(s: StoredTraining): ByteArray {
        val out=ByteArrayOutputStream(); val d=DataOutputStream(out)
        d.writeInt(0x42545832); d.writeInt(1)
        val c=s.config
        d.writeInt(c.preparationSeconds); d.writeInt(c.roundSeconds); d.writeInt(c.restSeconds); d.writeInt(c.rounds?:-1)
        listOf(c.preparationAlerts,c.roundAlerts,c.restAlerts).forEach { d.writeBoolean(it.warningEnabled); d.writeInt(it.warningSeconds); d.writeBoolean(it.countdownEnabled); d.writeBoolean(it.transitionEnabled) }
        d.writeBoolean(c.finishSoundEnabled); d.writeFloat(s.volume); d.writeBoolean(s.pause!=null)
        s.pause?.let { p -> d.writeUTF(p.identity); val q=p.checkpoint
            d.writeLong(q.sessionId); d.writeLong(q.activeElapsedMillis); d.writeLong(q.consumedThroughMillis)
            d.writeUTF(q.phase.name); d.writeLong(q.round); d.writeLong(q.remainingMillis); d.writeLong(q.cueGraceMillis) }
        d.flush(); val payload=out.toByteArray(); d.writeLong(CRC32().apply { update(payload) }.value); return out.toByteArray()
    }
}

