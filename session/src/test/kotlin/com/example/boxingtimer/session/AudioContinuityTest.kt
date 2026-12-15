package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class AudioContinuityTest {
    @ParameterizedTest @ValueSource(ints = [-1,-2,-3])
    fun `each current loss keeps workout running and never replays consumed warning`(change: Int) = runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.Start); f.at(5000)
            val epoch=f.controller.state.value.audioEpoch!!
            assertTrue(currentFocusLoss(change,4,4,true))
            f.controller.audioInterrupted(epoch)
            val count=f.output.plays.size
            f.controller.tick()
            assertEquals(count,f.output.plays.size)
            assertEquals(SessionStatus.RUNNING,f.controller.state.value.training!!.status)
            assertFalse(currentFocusLoss(1,4,4,true))
            f.at(12000)
            assertEquals(SoundClip.COUNTDOWN,f.output.plays.last().first)
            assertNotNull(f.controller.state.value.error)
        } finally {f.close()}
    }
    @Test fun `basic last rest warning interruption reaches round three`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.Configure(TrainingConfig(15,180,60,3)))
            f.controller.execute(SessionCommand.Start);f.at(485000)
            assertEquals(SoundClip.WARNING,f.output.plays.last().first)
            f.controller.audioInterrupted(f.controller.state.value.audioEpoch!!)
            assertEquals(10000L,f.controller.state.value.training!!.remainingMillis)
            f.at(495000)
            assertEquals(Phase.ROUND,f.controller.state.value.training!!.phase)
            assertEquals(3L,f.controller.state.value.training!!.round)
            assertEquals(SessionStatus.RUNNING,f.controller.state.value.training!!.status)
        } finally {f.close()}
    }
    @Test fun `quick rest transition without focus continues all phases to finish`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.Configure(TrainingConfig(15,45,15,2)))
            f.controller.execute(SessionCommand.Start);f.at(15000)
            f.output.focusGranted=false;f.at(60000)
            assertEquals(Phase.REST,f.controller.state.value.training!!.phase)
            assertEquals(15000L,f.controller.state.value.training!!.remainingMillis)
            assertEquals(SessionStatus.RUNNING,f.controller.state.value.training!!.status)
            f.output.focusGranted=true;f.at(65000);f.at(75000)
            assertEquals(2L,f.controller.state.value.training!!.round)
            f.at(120000);assertEquals(SessionStatus.COMPLETED,f.controller.state.value.training!!.status)
            assertEquals(SoundClip.FINISH,f.output.plays.last().first)
        } finally {f.close()}
    }
    @Test fun `temporary and persistent output failures never freeze healthy engine`()=runBlocking {
        for(result in listOf(AudioResult.NO_FOCUS,AudioResult.FAILED,AudioResult.NOT_READY,AudioResult.UNAVAILABLE,AudioResult.EXPIRED)) {
            val f=Fixture()
            try {
                f.output.forcedResult=result;f.controller.execute(SessionCommand.Start)
                f.at(5000);assertEquals(SessionStatus.RUNNING,f.controller.state.value.training!!.status)
                val warning=f.controller.state.value.error
                f.at(5100);assertEquals(warning,f.controller.state.value.error)
                assertNotNull(warning);assertNull(f.store.value.pause)
                f.at(45000);assertEquals(Phase.ROUND,f.controller.state.value.training!!.phase)
                f.at(60000);assertEquals(SessionStatus.COMPLETED,f.controller.state.value.training!!.status)
                assertTrue(f.output.plays.isEmpty())
            } finally {f.close()}
        }
    }
    @Test fun `manual pause and old epoch survive delayed audio events`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.Start);val old=f.controller.state.value.audioEpoch!!
            f.controller.execute(SessionCommand.Pause);val saved=f.store.value
            f.controller.audioInterrupted(old);assertEquals(SessionStatus.PAUSED,f.controller.state.value.training!!.status)
            assertEquals(saved,f.store.value)
            f.controller.execute(SessionCommand.Resume);val current=f.controller.state.value
            f.controller.audioInterrupted(old);assertEquals(current,f.controller.state.value)
            assertFalse(currentFocusLoss(-1,1,2,true));assertFalse(currentFocusLoss(-2,2,2,false))
            assertFalse(currentFocusLoss(1,2,2,true))
        } finally {f.close()}
    }
    @Test fun `service loss still pauses durably`()=runBlocking {
        val f=Fixture()
        try {
            f.controller.execute(SessionCommand.Start);f.output.forcedResult=AudioResult.SERVICE_LOST;f.at(5000)
            assertEquals(SessionStatus.PAUSED,f.controller.state.value.training!!.status)
            assertTrue(f.controller.state.value.pauseSaved)
        } finally {f.close()}
    }
    @Test fun `diagnostics are bounded and distinguish manual pause`()=runBlocking {
        val f=Fixture()
        try {
            repeat(200){f.controller.diagnostics.record("TEST")}
            assertEquals(128,f.controller.diagnostics.snapshot().size)
            f.controller.execute(SessionCommand.Start);f.controller.execute(SessionCommand.Pause)
            assertTrue(f.controller.diagnostics.snapshot().any{it.kind=="PAUSE_MANUAL"})
        } finally {f.close()}
    }
    @Test fun `focus request delay expires cue without replay`() {
        val clock=FakeClock()
        val fake=FakeOutput()
        val output=object:SampleOutput by fake {
            override fun requestFocus(epoch:AudioEpoch):Boolean {clock.now+=300;return true}
            override fun attempt(epoch:AudioEpoch,clip:SoundClip,volume:Float,current:()->Boolean):AudioResult =
                super<SampleOutput>.attempt(epoch,clip,volume,current)
        }
        runBlocking {
            val player=CueAudioPlayer(output,clock);player.prepare()
            val epoch=AudioEpoch("test",1);player.activate(epoch)
            val engine=TrainingEngine(TrainingConfig(),clock);val cue=engine.start().cues.single()
            assertEquals(AudioResult.EXPIRED,player.play(epoch,cue,.7f))
            assertEquals(AudioResult.IGNORED,player.play(epoch,cue,.7f));assertTrue(fake.plays.isEmpty())
        }
    }
}
