package com.example.boxingtimer.session

import com.example.boxingtimer.engine.TrainingConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class RoutineCardPresentationTest {
    @TempDir lateinit var dir: Path
    private fun routine(name: String = "Boxeo", config: TrainingConfig = TrainingConfig(15,45,15,2)) =
        Routine(RoutineReference("657c25e1-fdbf-4845-99bd-8143ab7387ad", name, 1), config)
    private val ready = SessionState(initialized = true)

    @Test fun `selected revision has indicator without use while other identity has use`() {
        val a = routine()
        val state = ready.copy(routine = a.reference, config = a.config)
        val selected = a.cardPresentation(state)
        assertTrue(selected.inUse); assertFalse(selected.showUse); assertFalse(selected.useEnabled)
        val sameName = a.copy(reference = a.reference.copy(id = "65a14a29-8a27-4065-95b3-7665b50e1cf1"))
        assertFalse(sameName.cardPresentation(state).inUse)
        assertTrue(sameName.cardPresentation(state).showUse)
        assertTrue(sameName.cardPresentation(state).useEnabled)
    }

    @Test fun `new revision is not mislabeled applied and can be applied explicitly`() {
        val a = routine()
        val edited = a.copy(reference = a.reference.copy(revision = 2))
        val model = edited.cardPresentation(ready.copy(routine = a.reference))
        assertFalse(model.inUse); assertTrue(model.previousRevisionApplied)
        assertTrue(model.showUse); assertTrue(model.useEnabled)
    }

    @Test fun `times use clock notation and total uses existing duration including only intermediate rests`() {
        val model = routine(config = TrainingConfig(15,180,60,3)).cardPresentation(ready)
        assertEquals("00:15", model.preparation); assertEquals("03:00", model.round); assertEquals("01:00", model.rest)
        assertEquals("3 rounds · Total 11:15", model.summary)
        assertEquals("2 rounds · Total 02:00", routine().cardPresentation(ready).summary)
        assertEquals("1 round · Total 01:00", routine(config = TrainingConfig(15,45,86400,1)).cardPresentation(ready).summary)
    }

    @Test fun `clock handles zero hour boundary and largest config without wrap`() {
        assertEquals("00:00", routineClock(0)); assertEquals("00:01", routineClock(1))
        assertEquals("59:59", routineClock(3599)); assertEquals("1:00:00", routineClock(3600))
        val model = routine(config = TrainingConfig(86400,86400,86400,9999)).cardPresentation(ready)
        assertEquals("24:00:00", model.round)
        assertEquals("Total 479952:00:00", model.total)
    }

    @Test fun `infinite routine never pretends finite total`() {
        val model = routine(config = TrainingConfig(15,25,15,null)).cardPresentation(ready)
        assertEquals("∞ rounds · Total indefinido", model.summary)
        assertEquals("00:25", model.round)
    }

    @Test fun `long names are preserved and measured font widths select readable fallback`() {
        val name = "Entrenamiento de boxeo con preparación y descansos prolongados"
        assertEquals(name, routine(name).cardPresentation(ready).name)
        assertTrue(routineMetricsFitRow(320f,65f))
        assertFalse(routineMetricsFitRow(320f,130f))
        assertTrue(routineMetricsFitRow(600f,130f))
        assertTrue(routineMetricsFitRow(259f,65f))
        assertFalse(routineMetricsFitRow(258f,65f))
        assertTrue(routineFooterFitsRow(300f,210f,70f))
        assertFalse(routineFooterFitsRow(300f,300f,90f))
    }

    @Test fun `busy uninitialized and closed states disable use`() {
        val a = routine()
        assertFalse(a.cardPresentation(ready, busy = true).useEnabled)
        assertFalse(a.cardPresentation(SessionState()).useEnabled)
        assertFalse(a.cardPresentation(ready.copy(closed = true)).useEnabled)
    }

    private suspend fun withPresenter(block: suspend (RoutinesPresenter, RoutineRepository, Fixture) -> Unit) {
        val r = RoutineRepository.create(dir.resolve("catalog.bin").toFile())
        val f = Fixture()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val p = RoutinesPresenter(r, f.controller, scope)
        try {
            f.controller.initialize()
            withTimeout(5000) { p.state.first { !it.loading } }
            block(p, r, f)
        } finally { scope.cancel(); r.close(); f.close() }
    }

    @Test fun `use updates both cards without starting or changing catalog bytes`() = runBlocking { withPresenter { p,r,f ->
        val a = r.create(RoutineDraft("Una")); val b = r.create(RoutineDraft("Otra"))
        val before = dir.resolve("catalog.bin").toFile().readBytes()
        p.use(a)
        assertTrue(a.cardPresentation(f.controller.state.value).inUse)
        assertTrue(b.cardPresentation(f.controller.state.value).showUse)
        p.use(b)
        assertTrue(a.cardPresentation(f.controller.state.value).showUse)
        assertFalse(a.cardPresentation(f.controller.state.value).inUse)
        assertFalse(b.cardPresentation(f.controller.state.value).showUse)
        assertTrue(b.cardPresentation(f.controller.state.value).inUse)
        assertNull(f.controller.state.value.training)
        assertArrayEquals(before, dir.resolve("catalog.bin").toFile().readBytes())
    } }

    @Test fun `menu edit duplicate and delete retain confirmation and selected snapshot`() = runBlocking { withPresenter { p,r,f ->
        val a = r.create(RoutineDraft("Original")); p.use(a)
        p.edit(a); assertEquals(a.reference.id, p.state.value.form!!.id)
        p.change(p.state.value.form!!.copy(name = "Editada")); p.save()
        val edited = r.list().single()
        assertTrue(edited.cardPresentation(f.controller.state.value).previousRevisionApplied)
        p.duplicate(edited)
        val copy = r.list().first { it.reference.id != a.reference.id }
        assertTrue(copy.cardPresentation(f.controller.state.value).showUse)
        p.askDelete(copy); assertEquals(copy, p.state.value.delete)
        p.askDelete(null); p.confirmDelete(); assertEquals(2,r.list().size)
        p.askDelete(copy); p.confirmDelete(); assertEquals(listOf(edited),r.list())
        assertEquals(a.reference, f.controller.state.value.routine)
        assertEquals(a.config, f.controller.state.value.config)
    } }

    @Test fun `active and paused snapshot stays selected and new revision stays disabled`() = runBlocking { withPresenter { p,r,f ->
        val a = r.create(RoutineDraft("En sesión")); val b = r.create(RoutineDraft("Otra")); p.use(a)
        f.controller.execute(SessionCommand.Start)
        assertTrue(a.cardPresentation(f.controller.state.value).inUse)
        assertFalse(b.cardPresentation(f.controller.state.value).useEnabled)
        f.controller.execute(SessionCommand.Pause)
        val checkpoint = f.store.value
        val edited = r.edit(a.reference.id,1,RoutineDraft("Editada",15,60,15,2))
        assertTrue(edited.cardPresentation(f.controller.state.value).previousRevisionApplied)
        assertFalse(edited.cardPresentation(f.controller.state.value).useEnabled)
        p.use(edited); assertNotNull(p.state.value.error)
        assertEquals(checkpoint,f.store.value)
        assertEquals(a.reference, f.controller.state.value.routine)
    } }

    @Test fun `failed use leaves indicators and persisted selection unchanged`() = runBlocking { withPresenter { p,r,f ->
        val a = r.create(RoutineDraft("Aplicada")); val b = r.create(RoutineDraft("Otra")); p.use(a)
        f.store.failWrites = true
        try {
            p.use(b); assertNotNull(p.state.value.error)
            assertTrue(a.cardPresentation(f.controller.state.value).inUse)
            assertTrue(b.cardPresentation(f.controller.state.value).showUse)
        } finally { f.store.failWrites = false }
    } }

    @Test fun `repeated card projection does not write catalog or session`() = runBlocking { withPresenter { p,r,f ->
        val a = r.create(RoutineDraft("Conservar")); p.use(a)
        val before = dir.resolve("catalog.bin").toFile().readBytes()
        val writes = f.store.writes
        repeat(100) { assertTrue(a.cardPresentation(f.controller.state.value).inUse) }
        assertEquals(writes,f.store.writes)
        assertArrayEquals(before,dir.resolve("catalog.bin").toFile().readBytes())
    } }
}
