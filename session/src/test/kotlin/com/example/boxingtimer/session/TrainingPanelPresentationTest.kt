package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrainingPanelPresentationTest {
    @Test fun `ready summary uses applied finite configuration`() {
        val state=SessionState(initialized=true,config=TrainingConfig(15,45,15,2))
        val p=state.trainingPanel()
        assertTrue(p.summary);assertEquals("02",p.rounds);assertEquals("00:45",p.roundTime)
        assertEquals("00:15",p.restTime);assertEquals("00:15",p.preparationTime)
        assertEquals("00:10",p.warningTime);assertEquals("02:00",p.totalTime)
        assertEquals("00:00",state.trainingPresentation().time)
    }
    @Test fun `infinite summary never invents finite duration`() {
        val p=SessionState(config=TrainingConfig(rounds=null)).trainingPanel()
        assertEquals("∞",p.rounds);assertEquals("Rounds ilimitados",p.roundsDescription)
        assertEquals("Indefinida",p.totalTime)
    }
    @Test fun `summary warning belongs only to round and respects disabled and custom values`() {
        val c=TrainingConfig(roundAlerts=PhaseAlerts(warningSeconds=7))
        assertEquals("00:07",SessionState(config=c).trainingPanel().warningTime)
        assertEquals("Desactivada",SessionState(config=c.copy(roundAlerts=PhaseAlerts(false))).trainingPanel().warningTime)
    }
    @Test fun `format retains hours and maximum total without truncation`() {
        assertEquals("00:00",trainingDuration(0));assertEquals("01:05",trainingDuration(65))
        assertEquals("24:00:00",trainingDuration(86400))
        assertEquals("479952:00:00",SessionState(config=TrainingConfig(86400,86400,86400,9999)).trainingPanel().totalTime)
    }
    private suspend fun withSession(block:suspend (Fixture)->Unit) {
        val f=Fixture();try {f.controller.execute(SessionCommand.Start);block(f)} finally {f.close()}
    }
    @Test fun `preparation replaces summary and reads actual time`()=runBlocking { withSession {f->
        assertFalse(f.controller.state.value.trainingPanel().summary)
        assertEquals("PREPARACIÓN",f.controller.state.value.trainingPanel().heading)
        assertEquals("00:15",f.controller.state.value.trainingPresentation().time)
    } }
    @Test fun `round heading and progress follow each actual round`()=runBlocking { withSession {f->
        f.at(15000);assertEquals("ROUND 1",f.controller.state.value.trainingPanel().heading)
        assertEquals("1 de 2",f.controller.state.value.trainingPanel().context)
        f.at(45000);assertEquals("ROUND 2",f.controller.state.value.trainingPanel().heading)
    } }
    @Test fun `rest heading never becomes a round heading`()=runBlocking { withSession {f->
        f.at(30000);assertEquals("DESCANSO",f.controller.state.value.trainingPanel().heading)
        assertEquals("Antes del Round 2",f.controller.state.value.trainingPanel().context)
    } }
    @Test fun `warning keeps phase heading and existing control contract`()=runBlocking { withSession {f->
        for((time,heading) in listOf(5000L to "PREPARACIÓN",20000L to "ROUND 1",35000L to "DESCANSO")) {
            f.at(time);val s=f.controller.state.value
            assertTrue(s.trainingPresentation().warning);assertEquals(heading,s.trainingPanel().heading)
            assertEquals(SessionCommand.Stop,s.trainingPresentation().primary)
            assertEquals(SessionCommand.Pause,s.trainingPresentation().secondary)
        }
    } }
    @Test fun `paused phase and remaining time survive recovery silently`()=runBlocking {
        val f=Fixture();f.controller.execute(SessionCommand.Start);f.at(20000)
        f.controller.execute(SessionCommand.Pause)
        val panel=f.controller.state.value.trainingPanel();val ui=f.controller.state.value.trainingPresentation()
        f.close();val recovered=Fixture(f.store)
        try {
            recovered.controller.initialize()
            assertEquals(panel,recovered.controller.state.value.trainingPanel())
            assertEquals(ui,recovered.controller.state.value.trainingPresentation())
            assertEquals("Pausado",ui.status);assertEquals("00:10",ui.time)
            assertEquals("ROUND 1",panel.heading);assertFalse(panel.summary);assertFalse(ui.warning)
            assertEquals(SessionCommand.Resume,ui.secondary);assertTrue(recovered.output.plays.isEmpty())
        } finally {recovered.close()}
    }
    @Test fun `stop restores summary and zero then start works without reset`()=runBlocking { withSession {f->
        f.at(20000);f.controller.execute(SessionCommand.Stop)
        val s=f.controller.state.value;assertTrue(s.trainingPanel().summary)
        assertEquals("Listo",s.trainingPresentation().status);assertEquals("00:00",s.trainingPresentation().time)
        assertEquals(SessionCommand.Start,s.trainingPresentation().primary);assertFalse(s.trainingPresentation().secondaryEnabled)
        f.controller.execute(SessionCommand.Start);assertEquals("PREPARACIÓN",f.controller.state.value.trainingPanel().heading)
    } }
    @Test fun `completion keeps finished zero without adding rest`()=runBlocking { withSession {f->
        f.at(60000);val s=f.controller.state.value
        assertFalse(s.trainingPanel().summary);assertEquals("Finalizado",s.trainingPanel().heading)
        assertEquals("00:00",s.trainingPresentation().time);assertNull(s.trainingPresentation().phaseKind)
        assertTrue(s.trainingPresentation().primary is SessionCommand.AcknowledgeCompletion)
    } }
    @Test fun `infinite active round has no fabricated total`()=runBlocking {
        val f=Fixture(MemoryStore(StoredTraining(TrainingConfig(0,15,15,null))))
        try {f.controller.execute(SessionCommand.Start)
            assertEquals("ROUND 1",f.controller.state.value.trainingPanel().heading)
            assertEquals("Rounds ilimitados",f.controller.state.value.trainingPanel().context)
        } finally {f.close()}
    }
}
