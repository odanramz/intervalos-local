package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class TrainingVisualsTest {
    @ParameterizedTest @EnumSource(Phase::class)
    fun `phase accent and warning precedence do not change presentation data`(phase:Phase) {
        val p=SessionState(initialized=true).trainingPresentation().copy(phaseKind=phase)
        val before=p.copy()
        assertEquals(when(phase){Phase.PREPARATION->0xFFFFD600L;Phase.ROUND->0xFF00E676L;Phase.REST->0xFFFF5252L},p.accentArgb())
        assertEquals(0xFFFF9800L,p.copy(warning=true).accentArgb())
        assertEquals(before,p)
    }
    @Test fun `custom warning threshold and pause keep existing timing and labels`() {
        val clock=FakeClock(0)
        val c=TrainingConfig(20,20,20,null,preparationAlerts=PhaseAlerts(warningSeconds=7))
        val engine=TrainingEngine(c,clock)
        fun state(snapshot:TrainingSnapshot)=SessionState(initialized=true,config=c,training=snapshot)
        var s=state(engine.start().snapshot)
        assertEquals(0xFFFFD600L,s.trainingPresentation().accentArgb())
        clock.now=13000;s=state(engine.poll().snapshot)
        assertEquals(0xFFFF9800L,s.trainingPresentation().accentArgb())
        assertEquals("PREPARACIÓN",s.trainingPanel().heading)
        s=state(engine.pause().snapshot)
        assertEquals("Pausado",s.trainingPresentation().status)
        assertEquals("00:07",s.trainingPresentation().time)
        assertEquals(0xFFFFD600L,s.trainingPresentation().accentArgb())
    }
    @Test fun `ready remains summary and white with unlimited total`() {
        val s=SessionState(initialized=true,config=TrainingConfig(rounds=null))
        assertTrue(s.trainingPanel().summary);assertEquals("Indefinida",s.trainingPanel().totalTime)
        assertEquals(0xFFFFFFFFL,s.trainingPresentation().accentArgb())
    }
    @Test fun `completion is white with zero and existing summary action`() {
        val clock=FakeClock(0);val config=TrainingConfig(0,1,0,1)
        val engine=TrainingEngine(config,clock);engine.start();clock.now=1000
        val s=SessionState(initialized=true,config=config,training=engine.poll().snapshot)
        assertEquals(0xFFFFFFFFL,s.trainingPresentation().accentArgb())
        assertEquals("Finalizado",s.trainingPanel().heading)
        assertEquals("00:00",s.trainingPresentation().time)
        assertEquals("Ver resumen",s.trainingPresentation().primaryLabel)
        assertFalse(s.trainingPanel().summary)
    }
}
