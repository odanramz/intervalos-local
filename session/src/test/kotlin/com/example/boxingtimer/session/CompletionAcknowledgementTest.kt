package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CompletionAcknowledgementTest {
    private fun command(s:SessionState)=SessionCommand.AcknowledgeCompletion(s.guard(),s.controllerOwner)
    private suspend fun complete(f:Fixture) { f.controller.execute(SessionCommand.Start);f.at(60000) }
    @Test fun `acknowledgement resets existing engine preserves all applied data and is silent`()=runBlocking {
        val ref=RoutineReference("65a14a29-8a27-4065-95b3-7665b50e1cf1","Boxeo",2)
        val f=Fixture(MemoryStore(StoredTraining(TrainingConfig(15,15,15,2),0.3f,routine=ref)))
        try {
            complete(f);val before=f.controller.state.value;val writes=f.store.writes;val plays=f.output.plays.toList()
            assertTrue(f.controller.execute(command(before)).accepted)
            val after=f.controller.state.value
            assertEquals(SessionStatus.READY,after.training!!.status)
            assertEquals(before.training!!.sessionId,after.training.sessionId)
            assertEquals(before.config,after.config);assertEquals(ref,after.routine);assertEquals(0.3f,after.volume)
            assertEquals(writes,f.store.writes);assertEquals(plays,f.output.plays)
            assertEquals("Listo",after.trainingPresentation().status);assertEquals("00:00",after.trainingPresentation().time)
            assertTrue(after.trainingPanel().summary);assertEquals(SessionCommand.Start,after.trainingPresentation().primary)
            assertFalse(after.trainingPresentation().secondaryEnabled)
            f.at(90000);assertEquals(SessionStatus.READY,f.controller.state.value.training!!.status)
        } finally {f.close()}
    }
    @Test fun `invalid ready running paused and stopped requests never change session`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.initialize()
            for(action in listOf<SessionCommand?>(null,SessionCommand.Start,SessionCommand.Pause,SessionCommand.Stop)) {
                if(action!=null)f.controller.execute(action)
                val before=f.controller.state.value
                assertFalse(f.controller.execute(command(before)).accepted);assertEquals(before,f.controller.state.value)
            }
        } finally {f.close()}
    }
    @Test fun `double press and old completion cannot acknowledge next completed session`()=runBlocking {
        val f=Fixture()
        try {
            complete(f);val old=command(f.controller.state.value)
            val results=coroutineScope { listOf(async{f.controller.execute(old)},async{f.controller.execute(old)}).awaitAll() }
            assertEquals(1,results.count {it.accepted})
            f.controller.execute(SessionCommand.Start);f.at(120000)
            assertEquals(SessionStatus.COMPLETED,f.controller.state.value.training!!.status)
            assertFalse(f.controller.execute(old).accepted)
        } finally {f.close()}
    }
    @Test fun `foreign controller completion cannot acknowledge another instance`()=runBlocking {
        val a=Fixture();val b=Fixture()
        try {complete(a);complete(b);assertFalse(b.controller.execute(command(a.controller.state.value)).accepted)}
        finally {a.close();b.close()}
    }
    @Test fun `cleanup blocks both presentation and controller until release without cancelling bell`()=runBlocking {
        var released=false
        val f=Fixture(cleanupFinished={released})
        val actions=NotificationActions()
        var promotions=0
        val port=object:TrainingServicePort {
            override fun promote(){promotions++}
            override fun show(notification:TrainingNotification){}
            override fun wake(needed:Boolean){}
            override fun end(keepPausedNotification:Boolean){released=true}
            override fun error(message:String){fail<Unit>(message)}
        }
        val coordinator=ForegroundSessionCoordinator(f.controller,actions,port)
        try {
            f.controller.initialize();coordinator.attach()
            coordinator.dispatch(actions.issue(SessionCommand.Start,f.controller.state.value).token)
            f.at(60000);val guard=coordinator.refresh()!!;val state=f.controller.state.value
            val stops=f.output.stops;val plays=f.output.plays.toList()
            assertEquals(SoundClip.FINISH,plays.last().first)
            val ui=state.trainingPresentation(serviceAttached=true)
            assertTrue(ui.completed);assertFalse(ui.primaryEnabled);assertEquals("Ver resumen",ui.primaryLabel)
            assertFalse(f.controller.execute(command(state)).accepted);assertEquals(stops,f.output.stops)
            coordinator.finish(guard) // La espera de 800 ms pertenece al servicio Android existente.
            assertTrue(released);assertFalse(coordinator.attached)
            assertTrue(f.controller.state.value.trainingPresentation(serviceAttached=false).primaryEnabled)
            assertTrue(f.controller.execute(command(f.controller.state.value)).accepted)
            assertEquals(plays,f.output.plays);assertEquals(1,promotions)
        } finally {f.close()}
    }
    @Test fun `new projections keep completion and explicit routine application still works`()=runBlocking {
        val f=Fixture()
        try {
            complete(f);val state=f.controller.state.value
            repeat(10){assertEquals("Finalizado",state.trainingPresentation().status);assertTrue(state.trainingPresentation().completed)}
            val r=Routine(RoutineReference("65a14a29-8a27-4065-95b3-7665b50e1cf1","Otra",1),TrainingConfig())
            assertTrue(f.controller.execute(SessionCommand.SelectRoutine(r)).accepted)
            assertEquals("Listo",f.controller.state.value.trainingPresentation().status)
            assertEquals(r.reference,f.controller.state.value.routine)
        } finally {f.close()}
    }
    @Test fun `process recreation restores config but not completed presentation`()=runBlocking {
        val f=Fixture();complete(f);f.close();val other=Fixture(f.store)
        try {other.controller.initialize();assertEquals("Listo",other.controller.state.value.trainingPresentation().status);assertTrue(other.output.plays.isEmpty())}
        finally {other.close()}
    }
    @Test fun `infinite session and manual stop never require summary acknowledgement`()=runBlocking {
        val f=Fixture(MemoryStore(StoredTraining(TrainingConfig(0,15,15,null))))
        try {
            f.controller.execute(SessionCommand.Start);f.at(120000)
            assertFalse(f.controller.state.value.trainingPresentation().completed)
            f.controller.execute(SessionCommand.Pause);f.controller.execute(SessionCommand.Stop)
            assertEquals("Listo",f.controller.state.value.trainingPresentation().status)
            assertFalse(f.controller.state.value.trainingPresentation().completed)
        } finally {f.close()}
    }
}
