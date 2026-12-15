package com.example.boxingtimer.session

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class RoutinesPresentationTest {
    @TempDir lateinit var dir:Path
    private suspend fun test(block:suspend (RoutinesPresenter,RoutineRepository,Fixture)->Unit) {
        val r=RoutineRepository.create(dir.resolve("routines.bin").toFile());val f=Fixture()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val p=RoutinesPresenter(r,f.controller,scope)
        try { f.controller.initialize(); withTimeout(5000){p.state.first {!it.loading}};block(p,r,f) }
        finally { scope.cancel();r.close();f.close() }
    }
    private suspend fun waitList(p:RoutinesPresenter,size:Int) { withTimeout(5000){p.state.first {it.routines.size==size}} }
    @Test fun `empty catalog invites create and save never starts or selects`()=runBlocking { test {p,_,f->
        assertTrue(p.state.value.routines.isEmpty());p.create();p.change(p.state.value.form!!.copy(name="Rutina"));p.save();waitList(p,1)
        assertNull(p.state.value.form);assertNull(f.controller.state.value.training);assertNull(f.controller.state.value.routine)
    } }
    @Test fun `use selects exact name and goes to training without start`()=runBlocking { test {p,r,f->
        val a=r.create(RoutineDraft("Boxeo"));p.page("routines");p.use(a)
        assertEquals("training",p.state.value.page);assertEquals("Boxeo",f.controller.state.value.routine!!.name)
        assertNull(f.controller.state.value.training)
    } }
    @Test fun `edit and duplicate save independently`()=runBlocking { test {p,r,f->
        val a=r.create(RoutineDraft("Boxeo"));p.edit(a);p.change(p.state.value.form!!.copy(name="Editada"));p.save()
        val edited=r.list().single();assertEquals(2L,edited.reference.revision)
        p.duplicate(edited);waitList(p,2);assertEquals(2,r.list().size);assertNull(f.controller.state.value.routine)
    } }
    @Test fun `delete requires confirmation and preserves applied copy explicitly`()=runBlocking { test {p,r,f->
        val a=r.create(RoutineDraft("Boxeo"));p.use(a);p.askDelete(a)
        assertEquals(1,r.list().size);p.askDelete(null);p.confirmDelete();assertEquals(1,r.list().size)
        p.askDelete(a);p.confirmDelete();waitList(p,0)
        assertEquals(a.reference,f.controller.state.value.routine)
        assertTrue(p.state.value.notice!!.contains("copia independiente"))
    } }
    @Test fun `field errors identify invalid minutes seconds counts name and warnings`() {
        val f=RoutineForm(name="",rounds="0",times=RoutineForm().times+mapOf("roundMin" to "-1","restSec" to "60"),warnings=RoutineForm().warnings+("preparation" to "86401"))
        assertTrue(f.errors().keys.containsAll(listOf("name","rounds","roundMin","restSec","preparationWarning")))
        assertThrows(IllegalArgumentException::class.java){f.draft()}
    }
    @Test fun `infinite form bypasses finite count and preserves alerts`() {
        val f=RoutineForm(name="Sin límite",infinite=true,rounds="",finish=false)
        assertTrue(f.errors().isEmpty());assertNull(f.draft().config().rounds);assertFalse(f.draft().finishSoundEnabled)
    }
    @Test fun `invalid save retains form and reports error`()=runBlocking { test {p,r,_->
        p.create();p.save();assertNotNull(p.state.value.form);assertNotNull(p.state.value.error);assertTrue(r.list().isEmpty())
    } }
    @Test fun `stale save preserves user input and does not overwrite catalog`()=runBlocking { test {p,r,_->
        val a=r.create(RoutineDraft("Antes"));p.edit(a);p.change(p.state.value.form!!.copy(name="Mi borrador"))
        r.edit(a.reference.id,1,RoutineDraft("Edición externa"));p.save()
        assertEquals("Mi borrador",p.state.value.form!!.name);assertNotNull(p.state.value.error)
        assertEquals("Edición externa",r.list().single().reference.name)
    } }
    @Test fun `active and paused sessions reject use from presenter`()=runBlocking { test {p,r,f->
        val a=r.create(RoutineDraft("Una"));val b=r.create(RoutineDraft("Otra"));p.use(a)
        f.controller.execute(SessionCommand.Start);p.use(b);assertNotNull(p.state.value.error);assertEquals(a.reference,f.controller.state.value.routine)
        f.controller.execute(SessionCommand.Pause);p.use(b);assertNotNull(p.state.value.error);assertEquals(a.reference,f.controller.state.value.routine)
    } }
    @Test fun `write failure keeps selection and reports error`()=runBlocking { test {p,r,f->
        val a=r.create(RoutineDraft("Una"));f.store.failWrites=true
        try {p.use(a);assertNotNull(p.state.value.error);assertNull(f.controller.state.value.routine)} finally {f.store.failWrites=false}
    } }
    @Test fun `repeated rendering reads never trigger writes and navigation protects draft`()=runBlocking { test {p,r,_->
        p.page("routines");p.create();p.change(p.state.value.form!!.copy(name="Pendiente"))
        repeat(100){p.state.value.form!!.errors()};assertTrue(r.list().isEmpty())
        p.page("training");assertTrue(p.state.value.discard);assertEquals("routines",p.state.value.page)
        p.discard(false);assertEquals("Pendiente",p.state.value.form!!.name)
        p.cancel();p.discard(true);assertNull(p.state.value.form)
    } }
    @Test fun `form roundtrip retains all stored configuration`() {
        val config=RoutineDraft("Exacta",0,120,0,null,finishSoundEnabled=false).config()
        val routine=Routine(RoutineReference(java.util.UUID.randomUUID().toString(),"Exacta",3),config)
        assertEquals(config,RoutineForm.from(routine).draft().config())
    }
    @Test fun `corrupt persistence leaves new draft available for recovery`()=runBlocking {
        dir.resolve("routines.bin").toFile().writeBytes(byteArrayOf(1,2,3))
        test {p,_,_->p.create();p.change(p.state.value.form!!.copy(name="Conservar"));p.save()
            assertEquals("Conservar",p.state.value.form!!.name);assertNotNull(p.state.value.error)}
    }
    @Test fun `concurrent save requests create a single routine`()=runBlocking { test {p,r,_->
        p.create();p.change(p.state.value.form!!.copy(name="Única"))
        coroutineScope { listOf(async {p.save()},async {p.save()}).awaitAll() }
        assertEquals(1,r.list().size)
    } }
    @Test fun `unchanged new editor exits without warning`()=runBlocking { test {p,_,_->
        p.page("routines");p.create();p.page("training")
        assertNull(p.state.value.form);assertFalse(p.state.value.discard);assertEquals("training",p.state.value.page)
    } }
    @Test fun `unchanged existing editor cancels directly`()=runBlocking { test {p,r,_->
        p.page("routines");p.edit(r.create(RoutineDraft("Igual")));p.cancel()
        assertNull(p.state.value.form);assertFalse(p.state.value.discard);assertEquals("routines",p.state.value.page)
    } }
    @Test fun `format only changes are not dirty`()=runBlocking { test {p,r,_->
        p.edit(r.create(RoutineDraft("Igual")));val f=p.state.value.form!!
        p.change(f.copy(name=" Igual ",rounds="03",times=f.times+("preparationSec" to "015"),warnings=f.warnings+("round" to "010")))
        p.cancel();assertNull(p.state.value.form);assertFalse(p.state.value.discard)
    } }
    @Test fun `discard goes to requested destination`()=runBlocking { test {p,_,_->
        p.page("routines");p.create();p.change(p.state.value.form!!.copy(name="Cambio"));p.page("training")
        assertTrue(p.state.value.discard);p.discard(true)
        assertEquals("training",p.state.value.page);assertNull(p.state.value.form)
    } }
    @Test fun `continuing edit retains every value and cancels pending destination`()=runBlocking { test {p,_,_->
        p.page("routines");p.create();val f=p.state.value.form!!.copy(name="Cambio",rounds="7",infinite=true,finish=false)
        p.change(f);p.page("training");p.discard(false)
        assertEquals(f,p.state.value.form);assertEquals("routines",p.state.value.page)
        p.cancel();p.discard(true);assertEquals("routines",p.state.value.page)
    } }
    @Test fun `reverting modifications restores clean baseline`()=runBlocking { test {p,_,_->
        p.create();val original=p.state.value.form!!;p.change(original.copy(name="Cambio"));p.change(original);p.cancel()
        assertNull(p.state.value.form);assertFalse(p.state.value.discard)
    } }
    @Test fun `invalid text and hidden finite count remain unsaved changes`() {
        val f=RoutineForm(infinite=true)
        assertFalse(f.equivalentTo(f.copy(rounds="4")))
        assertFalse(f.equivalentTo(f.copy(times=f.times+("roundSec" to "60"))))
        assertFalse(f.equivalentTo(f.copy(warnings=f.warnings+("round" to "abc"))))
        assertFalse(f.equivalentTo(f.copy(finish=false)))
        assertFalse(f.copy(rounds="-1").equivalentTo(f.copy(rounds="-01")))
        assertFalse(f.equivalentTo(f.copy(alerts=f.alerts+("round" to f.alerts.getValue("round").copy(countdownEnabled=false)))))
    }
    @Test fun `failed save retains dirty baseline and navigation protects input`()=runBlocking { test {p,r,_->
        val a=r.create(RoutineDraft("Antes"));p.page("routines");p.edit(a)
        p.change(p.state.value.form!!.copy(name="Borrador"));r.edit(a.reference.id,1,RoutineDraft("Externa"));p.save()
        p.page("training");assertTrue(p.state.value.discard);p.discard(false)
        assertEquals("Borrador",p.state.value.form!!.name)
    } }
    @Test fun `same page does not discard editor and repeated reads preserve it`()=runBlocking { test {p,_,_->
        p.page("routines");p.create();p.change(p.state.value.form!!.copy(name="Conservar"))
        repeat(20){p.page("routines");p.state.value.form!!.errors()}
        assertFalse(p.state.value.discard);assertEquals("Conservar",p.state.value.form!!.name)
    } }
    @Test fun `selected routine starts normally and total stays fixed through pause and catalog edits`()=runBlocking { test {p,r,f->
        val a=r.create(RoutineDraft("Dos minutos",15,45,15,2));p.use(a)
        assertEquals("Duración total estimada: 2:00",f.controller.state.value.config.durationDescription())
        assertTrue(f.controller.execute(SessionCommand.Start).accepted)
        f.controller.execute(SessionCommand.Pause)
        p.edit(a);p.change(p.state.value.form!!.copy(name="Nueva",rounds="3"));p.save()
        assertEquals("Dos minutos",f.controller.state.value.routine!!.name)
        assertEquals("Duración total estimada: 2:00",f.controller.state.value.config.durationDescription())
        assertEquals(com.example.boxingtimer.engine.SessionStatus.PAUSED,f.controller.state.value.training!!.status)
    } }
    @Test fun `recovered paused session remains protected through new presenter`()=runBlocking {
        val r=RoutineRepository.create(dir.resolve("routines.bin").toFile());val f=Fixture()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val a=r.create(RoutineDraft("Guardada"));val b=r.create(RoutineDraft("Otra"))
        r.use(a.reference.id,1,f.controller);f.controller.execute(SessionCommand.Start);f.controller.execute(SessionCommand.Pause)
        f.close()
        val recovered=Fixture(f.store)
        try {
            recovered.controller.initialize()
            val p=RoutinesPresenter(r,recovered.controller,scope)
            p.use(b)
            assertNotNull(p.state.value.error);assertEquals(a.reference,recovered.controller.state.value.routine)
            assertEquals(com.example.boxingtimer.engine.SessionStatus.PAUSED,recovered.controller.state.value.training!!.status)
            assertTrue(recovered.output.plays.isEmpty())
        } finally {recovered.close();scope.cancel();r.close()}
    }
    @Test fun `tab navigation filters applied notice without changing paused state or persistence`()=runBlocking { test {p,r,f->
        val a=r.create(RoutineDraft("Aplicada"));p.use(a)
        assertNotNull(p.state.value.trainingNotice(f.controller.state.value))
        val writes=f.store.writes
        repeat(3) {
            p.page("routines");assertNull(p.state.value.catalogNotice())
            p.page("training");assertNotNull(p.state.value.trainingNotice(f.controller.state.value))
        }
        assertEquals(writes,f.store.writes)
        f.controller.execute(SessionCommand.Start);f.controller.execute(SessionCommand.Pause)
        val paused=f.controller.state.value;val saved=f.store.value
        repeat(3) {
            p.page("routines");assertNull(p.state.value.catalogNotice())
            p.page("training");assertNull(p.state.value.trainingNotice(f.controller.state.value))
        }
        assertEquals(paused,f.controller.state.value);assertEquals(saved,f.store.value)
        assertNull(p.state.value.trainingNotice(paused.copy(routine=a.reference.copy(revision=2))))
    } }
}

