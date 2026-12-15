package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrainingMessagesTest {
    @Test fun `filter uses classification not translated text and preserves service message`() {
        val s=SessionState(error="Cualquier traducción",errorKind=SessionMessageKind.FOCUS_INFORMATION)
        assertNull(s.trainingMessage(null))
        assertEquals("Servicio interrumpido",s.trainingMessage("Servicio interrumpido")!!.text)
        assertEquals("Cualquier traducción",s.error)
        val unknown=SessionState(error="Un aviso fue interrumpido por el foco de audio.")
        assertTrue(unknown.trainingMessage(null)!!.attention)
    }
    @Test fun `other notices and important errors remain visible`() {
        for(text in listOf("Se omitió un aviso de audio.","Audio no disponible durante esta sesión.",
            "No se guardó la pausa", "No se pudo reproducir el aviso final", "Error desconocido")) {
            assertEquals(TrainingMessage(text,true),SessionState(error=text).trainingMessage("Información"))
        }
        assertEquals("Notificaciones permitidas.",SessionState().trainingMessage("Notificaciones permitidas.")!!.text)
    }
    @Test fun `focus information survives republishing but is hidden without state or persistence changes`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.Start);f.at(5000)
            val epoch=f.controller.state.value.audioEpoch!!
            val saved=f.store.value; val writes=f.store.writes
            val events=f.controller.diagnostics.snapshot()
            f.controller.audioInterrupted(epoch)
            assertEquals(SessionMessageKind.FOCUS_INFORMATION,f.controller.state.value.errorKind)
            assertNotNull(f.controller.state.value.error)
            repeat(10){assertNull(f.controller.state.value.trainingMessage(null))}
            assertEquals(saved,f.store.value);assertEquals(writes,f.store.writes)
            assertEquals(events,f.controller.diagnostics.snapshot())
            f.controller.execute(SessionCommand.Pause)
            assertEquals(SessionMessageKind.FOCUS_INFORMATION,f.controller.state.value.errorKind)
            assertNull(f.controller.state.value.trainingMessage(null))
            assertTrue(f.controller.state.value.pauseSaved)
            assertEquals("Pausado",f.controller.state.value.trainingPresentation().status)
            assertNotNull(f.store.value.pause)
            f.controller.execute(SessionCommand.Resume)
            assertEquals(SessionStatus.RUNNING,f.controller.state.value.training!!.status)
            // La republicación existente puede conservar el texto; no cambiar ese contrato.
            assertEquals(SessionMessageKind.FOCUS_INFORMATION,f.controller.state.value.errorKind)
            assertNull(f.controller.state.value.trainingMessage(null))
        } finally {f.close()}
    }
    @Test fun `important command error wins over focus information in either order and next tick`()=runBlocking {
        for(focusFirst in listOf(true,false)) {
            val f=Fixture()
            try {
                f.controller.execute(SessionCommand.Start)
                val epoch=f.controller.state.value.audioEpoch!!
                if(focusFirst)f.controller.audioInterrupted(epoch)
                f.controller.execute(SessionCommand.Configure(TrainingConfig()))
                if(!focusFirst)f.controller.audioInterrupted(epoch)
                f.at(100)
                val s=f.controller.state.value
                assertEquals(SessionMessageKind.ATTENTION,s.errorKind)
                assertTrue(s.trainingMessage(null)!!.text.contains("Detén la sesión"))
                assertEquals(SessionStatus.RUNNING,s.training!!.status)
            } finally {f.close()}
        }
    }
    @Test fun `audio omission stays visible after later focus callback`()=runBlocking {
        val f=Fixture()
        try {
            f.output.focusGranted=false;f.controller.execute(SessionCommand.Start)
            val message=f.controller.state.value.trainingMessage(null)
            f.controller.audioInterrupted(f.controller.state.value.audioEpoch!!)
            assertEquals(message,f.controller.state.value.trainingMessage(null))
            assertNotNull(message)
        } finally {f.close()}
    }
    @Test fun `pause persistence failure remains visible with hidden focus information`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            f.controller.audioInterrupted(f.controller.state.value.audioEpoch!!)
            f.store.failWrites=true
            f.controller.execute(SessionCommand.Pause)
            assertEquals(SessionStatus.PAUSED,f.controller.state.value.training!!.status)
            assertTrue(f.controller.state.value.trainingMessage(null)!!.attention)
            assertFalse(f.controller.state.value.pauseSaved)
        } finally {f.store.failWrites=false;f.close()}
    }
    @Test fun `recovered checkpoint stays paused without positive save message`()=runBlocking {
        val f=Fixture()
        f.controller.execute(SessionCommand.Start);f.at(5000);f.controller.execute(SessionCommand.Pause)
        val checkpoint=f.store.value.pause
        f.close()
        val recovered=Fixture(f.store)
        try {
            recovered.controller.initialize()
            val s=recovered.controller.state.value
            assertTrue(s.pauseSaved);assertEquals(checkpoint,recovered.store.value.pause)
            assertNull(s.trainingMessage(null));assertEquals("Pausado",s.trainingPresentation().status)
            assertTrue(recovered.output.plays.isEmpty())
        } finally {recovered.close()}
    }
}
