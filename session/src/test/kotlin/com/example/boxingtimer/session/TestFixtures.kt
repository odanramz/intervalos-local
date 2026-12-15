package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import java.io.IOException

internal class FakeClock(var now: Long = 100_000) : MonotonicClock {
    override fun nowMillis() = now
}
internal class MemoryStore(var value: StoredTraining = StoredTraining(TrainingConfig(15, 15, 15, 2))) : SessionStore {
    var failWrites = false
    var writes = 0
    override suspend fun read() = value
    override suspend fun write(value: StoredTraining) {
        if (failWrites) throw IOException("disco simulado no disponible")
        this.value = value
        writes++
    }
}
internal class FakeOutput : SampleOutput {
    var forcedResult: AudioResult? = null
    override fun attempt(epoch: AudioEpoch, clip: SoundClip, volume: Float, current: () -> Boolean): AudioResult =
        forcedResult ?: super.attempt(epoch, clip, volume, current)
    var loadSuccess = true
    var focusGranted = true
    var playSuccess = true
    var loads = 0
    var focusRequests = 0
    var stops = 0
    var releases = 0
    val plays = mutableListOf<Pair<SoundClip, Float>>()
    override suspend fun load(): Boolean { loads++; return loadSuccess }
    override fun requestFocus(epoch: AudioEpoch): Boolean { focusRequests++; return focusGranted }
    override fun play(clip: SoundClip, volume: Float): Boolean {
        if (playSuccess) plays += clip to volume
        return playSuccess
    }
    override fun stopAndAbandonFocus() { stops++ }
    override fun release() { releases++ }
}
internal class Fixture(val store: MemoryStore = MemoryStore(), cleanupFinished: () -> Boolean = { true }) {
    val clock = FakeClock()
    val output = FakeOutput()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val controller = SessionController(clock, store, CueAudioPlayer(output, clock), scope, automaticTicks = false, completionCleanupFinished = cleanupFinished)
    suspend fun close() { controller.close(); scope.cancel() }
    suspend fun at(activeMillis: Long) { clock.now = 100_000 + activeMillis; controller.tick() }
}
