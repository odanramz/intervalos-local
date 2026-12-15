package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.*
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private class MasterMemory(var value: Boolean = true) : AudioMasterStore {
    var failRead = false; var failWrite = false
    override suspend fun read(): Boolean { if(failRead) throw IOException("lectura"); return value }
    override suspend fun write(enabled: Boolean) { if(failWrite) throw IOException("escritura"); value=enabled }
}
class Stage11Test {
    @TempDir lateinit var dir: Path
    @ParameterizedTest @ValueSource(ints=[0,1,3,9,10,11])
    fun `short phases validate and keep engine rules`(seconds:Int) {
        val f=RoutineForm(name="Corta",times=RoutineForm().times+mapOf("preparationMin" to "0","preparationSec" to "$seconds",
            "roundMin" to "0","roundSec" to "${seconds.coerceAtLeast(1)}","restMin" to "0","restSec" to "$seconds"))
        assertTrue(f.errors().isEmpty()); val c=f.draft().config()
        assertEquals(10,c.preparationAlerts.warningSeconds); assertTrue(c.preparationAlerts.warningEnabled)
        var now=0L; val engine=TrainingEngine(c,{now}); val cues=engine.start().cues.toMutableList()
        for(t in 1..seconds*1000) { now=t.toLong(); cues+=engine.poll().cues }
        if(seconds<10) assertFalse(cues.any { it.phase==Phase.PREPARATION && it.id.kind==CueKind.WARNING })
        assertEquals(c.preparationSeconds,seconds)
    }
    @Test fun `duration limits rounds and infinite preserve validation`() {
        val f=RoutineForm(name="Límite",times=RoutineForm().times+mapOf("roundMin" to "1440","roundSec" to "00"),rounds="9999")
        assertTrue(f.errors().isEmpty());assertEquals(86400,f.draft().roundSeconds)
        assertFalse(f.copy(times=f.times+("roundSec" to "1")).errors().isEmpty())
        assertFalse(f.copy(rounds="10000").errors().isEmpty())
        assertNull(f.copy(infinite=true,rounds="").draft().rounds)
        assertFalse(f.copy(times=f.times+mapOf("roundMin" to "0","roundSec" to "0")).errors().isEmpty())
    }
    private fun historical()=RoutineDraft("Anterior",roundAlerts=PhaseAlerts(false,7,false,false),finishSoundEnabled=false)
    @Test fun `historical form name edits preserve all phase settings`() {
        val r=Routine(RoutineReference("00000000-0000-0000-0000-000000000001","Anterior",2),historical().config())
        val f=RoutineForm.from(r);assertFalse(f.unified)
        assertEquals(r.config,f.copy(name="Otro nombre").draft().config())
        val converted=f.unify(false,true)
        assertTrue(converted.unified);assertTrue(converted.finish)
        assertTrue(converted.alerts.values.all { !it.warningEnabled && it.countdownEnabled && it.transitionEnabled && it.warningSeconds==10 })
        assertFalse(converted.equivalentTo(f));assertFalse(f.finish)
        val text=f.alertComparison(false,true).joinToString()
        assertTrue(text.contains("7 s"));assertTrue(text.contains("Finalización"));assertTrue(text.contains("entrada desactivado"))
    }
    @Test fun `unification cancellation failed save and active session remain independent`()=runBlocking {
        val repo=RoutineRepository.create(dir.resolve("catalog.bin").toFile());val fixture=Fixture()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val p=RoutinesPresenter(repo,fixture.controller,scope)
        try {
            fixture.controller.initialize();withTimeout(5000){p.state.first{!it.loading}}
            val old=repo.create(historical());p.use(old);fixture.controller.execute(SessionCommand.Start);fixture.controller.execute(SessionCommand.Pause)
            val paused=fixture.store.read()
            p.edit(old);p.change(p.state.value.form!!.unify(true,false));p.cancel();assertTrue(p.state.value.discard)
            p.discard(true);assertEquals(old,repo.list().single());assertEquals(paused,fixture.store.read())
            p.edit(old);p.change(p.state.value.form!!.unify(false,true))
            repo.edit(old.reference.id,old.reference.revision,historical().copy(name="Externa"))
            p.save();assertNotNull(p.state.value.error);assertNotNull(p.state.value.form)
            assertEquals(historical().config(),repo.list().single().config);assertEquals(paused,fixture.store.read())
        } finally {scope.cancel();repo.close();fixture.close()}
    }
    @Test fun `short over threshold historical rule changes do not normalize stored values`()=runBlocking {
        val repo=RoutineRepository.create(dir.resolve("short.bin").toFile())
        try { val r=repo.create(RoutineDraft("Corta",roundSeconds=5,roundAlerts=PhaseAlerts(warningSeconds=46)))
            assertEquals(46,repo.list().single().config.roundAlerts.warningSeconds);assertEquals(5,r.config.roundSeconds)
        } finally {repo.close()}
    }
    @Test fun `layout switches to single column for narrow windows and large fonts`() {
        assertTrue(routineEditorTwoColumns(360f,1f));assertFalse(routineEditorTwoColumns(320f,1f))
        assertFalse(routineEditorTwoColumns(800f,2f));assertTrue(routineEditorTwoColumns(800f,1.3f))
    }
    @Test fun `master starts closed and read error never silently enables`()=runBlocking {
        val gate=AudioGate();val store=MasterMemory().apply{failRead=true};val m=AudioMaster(store,gate)
        assertFalse(gate.enabled());m.load();assertFalse(gate.enabled());assertNotNull(m.state.value.error)
        m.setEnabled(true);assertFalse(gate.enabled())
        store.failRead=false;m.load();assertTrue(gate.enabled());assertTrue(m.state.value.loaded)
    }
    @Test fun `disable is immediate even when persistence fails and activation waits for commit`()=runBlocking {
        val gate=AudioGate();val store=MasterMemory();var stopped=0;val m=AudioMaster(store,gate){stopped++}
        m.load();store.failWrite=true;m.setEnabled(false)
        assertFalse(gate.enabled());assertTrue(store.value);assertEquals(1,stopped);assertNotNull(m.state.value.error)
        m.setEnabled(true);assertFalse(gate.enabled())
        store.failWrite=false;m.setEnabled(true);assertTrue(gate.enabled());assertNull(m.state.value.error)
    }
    @Test fun `enabling is blocked until durable write completes`()=runBlocking {
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val gate=AudioGate()
        val store=object:AudioMasterStore {override suspend fun read()=false
            override suspend fun write(enabled:Boolean){entered.complete(Unit);release.await()} }
        val m=AudioMaster(store,gate);m.load();val job=launch{m.setEnabled(true)};entered.await()
        assertFalse(gate.enabled());assertTrue(m.state.value.busy);release.complete(Unit);job.join();assertTrue(gate.enabled())
    }
    @Test fun `master datastore reopens and invalid bytes stay intact`()=runBlocking {
        val file=dir.resolve("master.bin").toFile();var store=DataStoreAudioMaster.create(file)
        try {assertTrue(store.read());store.write(false)} finally {store.close()}
        store=DataStoreAudioMaster.create(file);try{assertFalse(store.read())}finally{store.close()}
        val broken=file.readBytes().also{it[8]=(it[8].toInt() xor 1).toByte()};file.writeBytes(broken)
        store=DataStoreAudioMaster.create(file);val gate=AudioGate();val m=AudioMaster(store,gate)
        try{m.load();assertFalse(gate.enabled());assertNotNull(m.state.value.error);assertArrayEquals(broken,file.readBytes())}finally{store.close()}
    }
    @Test fun `muted training consumes cues without focus pause or changing checkpoint profile`()=runBlocking {
        val clock=FakeClock(0);val backend=FakeOutput();val gate=AudioGate();val store=MemoryStore();val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val controller=SessionController(clock,store,CueAudioPlayer(GatedSampleOutput(backend,gate),clock),scope,false,nextSounds={crownoDefaults()})
        try {
            controller.execute(SessionCommand.Start);assertEquals(SessionStatus.RUNNING,controller.state.value.training?.status)
            assertEquals(0,backend.focusRequests);assertTrue(backend.plays.isEmpty());clock.now=5000;controller.tick()
            gate.setEnabled(true);controller.tick();assertTrue(backend.plays.isEmpty())
            clock.now=12000;controller.tick();assertEquals(1,backend.plays.size)
            gate.setEnabled(false);assertTrue(backend.stops>0);clock.now=13000;controller.tick()
            assertEquals(SessionStatus.RUNNING,controller.state.value.training?.status);assertEquals(1,backend.plays.size)
            controller.execute(SessionCommand.Pause);val checkpoint=store.read()
            gate.setEnabled(true);assertEquals(checkpoint,store.read());assertEquals(crownoDefaults(),store.read().sounds)
            controller.execute(SessionCommand.Resume);controller.tick();assertEquals(1,backend.plays.size)
            assertEquals(.7f,controller.state.value.volume)
        }finally{controller.close();scope.cancel()}
    }
    @Test fun `gate serializes in flight playback and disable then rejects future focus`() {
        val gate=AudioGate();gate.setEnabled(true);val entered=CountDownLatch(1);val release=CountDownLatch(1)
        val stopped=CountDownLatch(1);gate.registerStop{stopped.countDown()}
        val playing=Thread{gate.guarded(Unit){entered.countDown();check(release.await(5,TimeUnit.SECONDS))}}
        playing.start();assertTrue(entered.await(5,TimeUnit.SECONDS));val off=Thread{gate.setEnabled(false)};off.start()
        release.countDown();playing.join(5000);off.join(5000)
        assertFalse(playing.isAlive);assertFalse(off.isAlive);assertEquals(0,stopped.count)
        var played=false;gate.guarded(Unit){played=true};assertFalse(played)
    }
    @Test fun `preview mute cancels callbacks and no replay on enable`()=runBlocking {
        val gate=AudioGate();var ready:()->Unit={};var played=0;var stopped=0
        val backend=object:PreviewOutput {
            override fun prepare(clip:SoundClip,volume:Float,readyCallback:()->Unit,ended:()->Unit,failed:()->Unit){ready=readyCallback}
            override fun play():Boolean{played++;return true};override fun stop(){stopped++}
        }
        val preview=SoundPreview(GatedPreviewOutput(backend,gate)){gate.enabled()};val m=AudioMaster(MasterMemory(),gate){preview.stop()}
        m.load();preview.visible(true);preview.play(SoundChoice.CROWNO_WHISTLE,.7f)
        m.setEnabled(false);ready();assertEquals(0,played);assertNull(preview.state.value.sound)
        m.setEnabled(true);ready();assertEquals(0,played)
        preview.play(SoundChoice.CROWNO_WHISTLE,.7f);ready();assertEquals(1,played)
        m.setEnabled(false);assertTrue(stopped>0);assertNull(preview.state.value.sound)
    }
    @Test fun `restoring defaults only changes choices and button uses new defaults`()=runBlocking {
        val gate=AudioGate();val master=AudioMaster(MasterMemory(false),gate);master.load()
        val prefs=MemorySounds(SoundProfile());val p=SoundsPresenter(prefs);p.load()
        assertTrue(p.state.value.canRestoreDefaults());val before=master.state.value
        p.defaults();assertEquals(crownoDefaults(),prefs.profile);assertFalse(p.state.value.canRestoreDefaults())
        assertEquals(before,master.state.value);assertFalse(gate.enabled())
        assertFalse(p.state.value.copy(busy=true,profile=SoundProfile()).canRestoreDefaults())
    }
    @Test fun `enabled gate preserves normal focus failures and sample selection`()=runBlocking {
        val gate=AudioGate();val backend=FakeOutput();val player=CueAudioPlayer(GatedSampleOutput(backend,gate))
        player.configure(crownoDefaults());player.prepare();val epoch=AudioEpoch("focus",1);player.activate(epoch)
        val cue=TrainingCue(CueId(1,0,CueKind.PHASE_START),Phase.ROUND,1,0,0,0)
        gate.setEnabled(true);backend.focusGranted=false
        assertEquals(AudioResult.NO_FOCUS,player.play(epoch,cue,.7f));assertEquals(1,backend.focusRequests)
        backend.focusGranted=true;assertEquals(AudioResult.IGNORED,player.play(epoch,cue,.7f))
        val next=cue.copy(id=CueId(1,1,CueKind.PHASE_START))
        assertEquals(AudioResult.PLAYED,player.play(epoch,next,.7f))
        assertEquals(listOf(SoundClip.CROWNO_BELL_ONE to .7f),backend.plays)
        gate.setEnabled(false);assertEquals(AudioResult.MUTED,player.play(epoch,next.copy(id=CueId(1,2,CueKind.PHASE_START)),.7f))
        player.close()
    }
    @Test fun `concurrent master writes are serialized in order`()=runBlocking {
        val entered=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>();val writes=mutableListOf<Boolean>()
        val store=object:AudioMasterStore {override suspend fun read()=true
            override suspend fun write(enabled:Boolean){if(!enabled){entered.complete(Unit);release.await()};writes+=enabled} }
        val gate=AudioGate();val m=AudioMaster(store,gate);m.load()
        val off=launch{m.setEnabled(false)};entered.await();assertFalse(gate.enabled())
        val on=launch{m.setEnabled(true)};yield();assertTrue(writes.isEmpty())
        release.complete(Unit);joinAll(off,on);assertEquals(listOf(false,true),writes);assertTrue(gate.enabled())
    }
    @Test fun `conversion saves only after explicit save and keeps applied paused config`()=runBlocking {
        val repo=RoutineRepository.create(dir.resolve("convert.bin").toFile());val fixture=Fixture()
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined);val p=RoutinesPresenter(repo,fixture.controller,scope)
        try {
            fixture.controller.initialize();withTimeout(5000){p.state.first{!it.loading}}
            val r=repo.create(historical());p.use(r);fixture.controller.execute(SessionCommand.Start);fixture.controller.execute(SessionCommand.Pause)
            val applied=fixture.store.read();p.edit(r);p.change(p.state.value.form!!.unify(true,true))
            assertEquals(r,repo.list().single());p.save()
            assertEquals(2,repo.list().single().reference.revision.toInt());assertTrue(RoutineForm.from(repo.list().single()).unified)
            assertEquals(applied,fixture.store.read());assertEquals(SessionStatus.PAUSED,fixture.controller.state.value.training?.status)
        }finally{scope.cancel();repo.close();fixture.close()}
    }

}
