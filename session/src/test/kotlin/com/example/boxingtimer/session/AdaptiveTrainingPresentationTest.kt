package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AdaptiveTrainingPresentationTest {
    @Test fun `wide short space selects side by side while portrait stays unchanged`() {
        assertTrue(useWideTraining(780f,270f,170f,140f,240f))
        assertFalse(useWideTraining(360f,650f,170f,140f,240f))
        assertFalse(useWideTraining(780f,800f,170f,140f,240f))
    }
    @Test fun `measured controls must fit their allocated width`() {
        assertFalse(useWideTraining(600f,270f,250f,180f,240f))
        assertTrue(useWideTraining(900f,270f,250f,180f,240f))
        assertFalse(useWideTraining(0f,270f,170f,140f,240f))
    }
    @Test fun `label choice uses measured fit including exact boundary`() {
        assertEquals("PREPARACIÓN",adaptiveIndicatorLabel("PREPARACIÓN","PREP.",90f,90f))
        assertEquals("PREP.",adaptiveIndicatorLabel("PREPARACIÓN","PREP.",91f,90f))
        assertEquals("AVISO",adaptiveIndicatorLabel("ADVERTENCIA","AVISO",150f,90f))
        assertEquals("TOTAL",adaptiveIndicatorLabel("TOTAL","TOTAL",50f,90f))
    }
    private val routine=RoutineReference("65a14a29-8a27-4065-95b3-7665b50e1cf1","Boxeo",1)
    private val notice=RoutinesUiState(notice="Texto independiente del idioma",noticeKind=RoutineNoticeKind.APPLIED,appliedNoticeRoutine=routine)
    @Test fun `catalog hides only applied notice without clearing shared state`() {
        assertNull(notice.catalogNotice())
        assertEquals("Texto independiente del idioma",notice.notice)
        assertEquals(notice.notice,notice.trainingNotice(SessionState(initialized=true,routine=routine)))
        assertNull(RoutinesUiState().catalogNotice())
    }
    @Test fun `catalog confirmations and errors remain available independently`() {
        listOf("Rutina guardada", "Copia guardada", "Rutina eliminada", "Configuración conservada como copia").forEach { text ->
            val ui=notice.copy(notice=text,noticeKind=RoutineNoticeKind.CATALOG,error="No se pudo guardar")
            assertEquals(text,ui.catalogNotice())
            assertEquals("No se pudo guardar",ui.error)
        }
        assertEquals("Error de lectura",notice.copy(error="Error de lectura").error)
    }
    @Test fun `applied notice requires initialized matching selection`() {
        assertNull(notice.trainingNotice(SessionState(routine=routine)))
        assertEquals(notice.notice,notice.trainingNotice(SessionState(initialized=true,routine=routine)))
        assertNull(notice.trainingNotice(SessionState(initialized=true,routine=routine.copy(revision=2))))
    }
    @Test fun `catalog notice stays out of training regardless of text`() {
        assertNull(notice.copy(noticeKind=RoutineNoticeKind.CATALOG).trainingNotice(SessionState(initialized=true,routine=routine)))
    }
    @Test fun `running paused and completed suppress start invitation without altering session`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.SelectRoutine(Routine(routine,TrainingConfig(15,15,15,2))))
            assertEquals(notice.notice,notice.trainingNotice(f.controller.state.value))
            f.controller.execute(SessionCommand.Start)
            val before=f.controller.state.value
            repeat(10){assertNull(notice.trainingNotice(f.controller.state.value));f.controller.state.value.trainingPanel()}
            assertEquals(before,f.controller.state.value)
            f.controller.execute(SessionCommand.Pause);assertNull(notice.trainingNotice(f.controller.state.value))
            assertTrue(f.controller.state.value.pauseSaved)
            f.controller.execute(SessionCommand.Resume);f.at(60000)
            assertEquals(SessionStatus.COMPLETED,f.controller.state.value.training!!.status)
            assertNull(notice.trainingNotice(f.controller.state.value))
            assertTrue(f.controller.state.value.trainingPresentation().primary is SessionCommand.AcknowledgeCompletion)
        } finally {f.close()}
    }
    @Test fun `stop restores contextual notice without starting a session`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.SelectRoutine(Routine(routine,TrainingConfig())))
            f.controller.execute(SessionCommand.Start);f.controller.execute(SessionCommand.Stop)
            assertEquals(notice.notice,notice.trainingNotice(f.controller.state.value))
            assertEquals("Listo",f.controller.state.value.trainingPresentation().status)
        } finally {f.close()}
    }
    @Test fun `infinite summary remains independent of layout choice`() {
        val s=SessionState(initialized=true,config=TrainingConfig(rounds=null))
        repeat(5) {useWideTraining(780f,270f,170f,140f,240f);assertEquals("Indefinida",s.trainingPanel().totalTime)}
        assertEquals("∞",s.trainingPanel().rounds)
    }
}
