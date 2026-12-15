package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrainingPresentationTest {
    @Test fun `ready controls and loading are derived from state`() {
        assertFalse(SessionState().trainingPresentation().primaryEnabled)
        val ui = SessionState(initialized = true).trainingPresentation()
        assertEquals("Listo", ui.status)
        assertEquals("00:00", ui.time)
        assertEquals(SessionCommand.Start, ui.primary)
        assertFalse(ui.secondaryEnabled)
    }
    @Test fun `stop confirms ready zero and start begins complete preparation`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start); f.at(5_000)
            assertTrue(f.controller.execute(SessionCommand.Stop).accepted)
            val stopped = f.controller.state.value.trainingPresentation()
            assertEquals("Listo", stopped.status); assertEquals("00:00", stopped.time)
            assertEquals(SessionCommand.Start, stopped.primary)
            f.controller.execute(stopped.primary)
            val timer = f.controller.state.value.training!!
            assertEquals(SessionStatus.RUNNING, timer.status)
            assertEquals(Phase.PREPARATION, timer.phase)
            assertEquals(15_000L, timer.remainingMillis)
        } finally { f.close() }
    }
    @Test fun `failed stop never displays ready`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start); f.at(5_000); f.store.failWrites = true
            assertFalse(f.controller.execute(SessionCommand.Stop).accepted)
            val ui = f.controller.state.value.trainingPresentation()
            assertEquals("Pausado", ui.status); assertEquals("00:10", ui.time)
            assertEquals(SessionCommand.Stop, ui.primary)
            assertNotNull(f.controller.state.value.error)
        } finally { f.store.failWrites = false; f.close() }
    }
    @Test fun `pause and resume labels follow confirmed controller`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            assertEquals("Pausar", f.controller.state.value.trainingPresentation().secondaryLabel)
            f.controller.execute(SessionCommand.Pause)
            val paused = f.controller.state.value.trainingPresentation()
            assertEquals("Reanudar", paused.secondaryLabel)
            assertEquals(SessionCommand.Resume, paused.secondary)
            assertFalse(paused.canConfigure)
            f.controller.execute(paused.secondary)
            assertEquals("En ejecución", f.controller.state.value.trainingPresentation().status)
        } finally { f.close() }
    }
    @Test fun `completed offers summary and no pause`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start); f.at(60_000)
            val ui = f.controller.state.value.trainingPresentation()
            assertEquals("Finalizado", ui.status); assertEquals("00:00", ui.time)
            assertTrue(ui.primary is SessionCommand.AcknowledgeCompletion); assertEquals("Ver resumen",ui.primaryLabel); assertFalse(ui.secondaryEnabled)
        } finally { f.close() }
    }
    @Test fun `warning preserves phase and disappears on pause`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start); f.at(5_000)
            val ui = f.controller.state.value.trainingPresentation()
            assertTrue(ui.warning); assertEquals(Phase.PREPARATION, ui.phaseKind)
            f.controller.execute(SessionCommand.Pause)
            assertFalse(f.controller.state.value.trainingPresentation().warning)
        } finally { f.close() }
    }
    @Test fun `busy disables controls without pretending session stopped`() = runBlocking {
        val f = Fixture()
        try {
            f.controller.execute(SessionCommand.Start)
            val ui = f.controller.state.value.trainingPresentation(true)
            assertEquals("En ejecución", ui.status)
            assertFalse(ui.primaryEnabled); assertFalse(ui.secondaryEnabled); assertFalse(ui.canConfigure)
        } finally { f.close() }
    }
    @Test fun `infinite rounds have explicit label`() {
        assertEquals("Round 1 · Sin límite", SessionState(initialized = true, config = TrainingConfig(rounds = null)).trainingPresentation().round)
    }
}
