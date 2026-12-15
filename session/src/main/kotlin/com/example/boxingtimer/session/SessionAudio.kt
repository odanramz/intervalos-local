package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*

enum class SoundClip(val fileName: String, val durationMillis: Long, val privateResource: Boolean = false) {
    WARNING("warning_triple", 340), COUNTDOWN("countdown", 90),
    PREPARATION("preparation", 250), ROUND("round_start", 420),
    REST("rest_start", 360), FINISH("finish", 650),
    CROWNO_WHISTLE("signal_short", 138),
    CROWNO_BELL_ONE("signal_long", 2211),
    CROWNO_BELL_THREE("signal_triple", 3327),
    CROWNO_ALERT("signal_alert", 966),
    CROWNO_BUZZER("signal_buzz", 2195),

}

data class AudioEpoch(val session: String, val generation: Long)
enum class AudioResult { PLAYED, IGNORED, MUTED, NOT_READY, NO_FOCUS, FAILED, UNAVAILABLE, SERVICE_LOST, EXPIRED }

interface SampleOutput {
    suspend fun load(): Boolean
    fun requestFocus(epoch: AudioEpoch): Boolean
    fun play(clip: SoundClip, volume: Float): Boolean
    fun attempt(epoch: AudioEpoch, clip: SoundClip, volume: Float, current: () -> Boolean): AudioResult {
        if (!current()) return AudioResult.EXPIRED
        if (!requestFocus(epoch)) return AudioResult.NO_FOCUS
        if (!current()) { stopAndAbandonFocus(); return AudioResult.EXPIRED }
        return if (play(clip, volume)) AudioResult.PLAYED else {
            stopAndAbandonFocus(); AudioResult.FAILED
        }
    }
    fun stopAndAbandonFocus()
    fun unload() = stopAndAbandonFocus()
    fun release()
}

interface SessionAudio {
    fun configure(profile: SoundProfile) { require(profile == SoundProfile()) }
    suspend fun prepare(): Boolean
    fun activate(epoch: AudioEpoch)
    fun play(epoch: AudioEpoch, cue: TrainingCue, volume: Float): AudioResult
    fun silence()
    fun unload() = silence()
    fun close()
}

/** Política verificable sin Android. La implementación Android de SampleOutput usa SoundPool. */
class CueAudioPlayer(private val output: SampleOutput, private val clock: MonotonicClock? = null,
    private val catalog: AvailableSounds = AvailableSounds()) : SessionAudio {
    private var ready = false
    private var closed = false
    private var unavailable = false
    private var active: AudioEpoch? = null
    private var identity: String? = null
    private var phaseIndex = -1L
    private val consumed = mutableSetOf<CueId>()
    private var profile = SoundProfile()

    override fun configure(profile: SoundProfile) {
        check(active == null) { "No cambiar sonidos de una salida activa" }
        profile.validate()
        this.profile = catalog.effective(profile) // No reescribe preferencias ni checkpoints.
    }

    override suspend fun prepare(): Boolean {
        check(!closed)
        if (!ready || unavailable) ready = output.load()
        if (ready) unavailable = false
        return ready
    }

    override fun activate(epoch: AudioEpoch) {
        check(!closed)
        output.stopAndAbandonFocus()
        if (identity != epoch.session) {
            identity = epoch.session
            consumed.clear()
            phaseIndex = -1
        }
        active = epoch
    }

    override fun play(epoch: AudioEpoch, cue: TrainingCue, volume: Float): AudioResult {
        require(volume.isFinite() && volume in 0f..1f)
        if (closed || epoch != active || cue.id.phaseIndex < phaseIndex) return AudioResult.IGNORED
        if (cue.id.phaseIndex > phaseIndex) {
            phaseIndex = cue.id.phaseIndex
            consumed.clear() // Espacio acotado incluso con rounds infinitos.
        }
        if (!consumed.add(cue.id)) return AudioResult.IGNORED
        if (volume == 0f) return AudioResult.MUTED
        if (unavailable) return AudioResult.UNAVAILABLE
        if (!ready) return AudioResult.NOT_READY
        val clip = when (cue.id.kind) {
            CueKind.WARNING -> profile.warning.clip
            CueKind.COUNTDOWN -> profile.countdown.clip
            CueKind.FINISHED -> profile.finish.clip
            CueKind.PHASE_START -> when (cue.phase) {
                Phase.PREPARATION -> profile.preparation.clip
                Phase.ROUND -> profile.round.clip
                Phase.REST -> profile.rest.clip
                null -> error("Una transición necesita fase destino")
            }
        }
        val result = output.attempt(epoch, clip, volume) {
            val now = clock?.nowMillis()
            epoch == active && (now == null || now - cue.observedAtMillis + cue.latenessMillis <= 250)
        }
        if (result == AudioResult.UNAVAILABLE) unavailable = true
        return result
    }

    override fun silence() {
        active = null
        output.stopAndAbandonFocus()
    }

    override fun close() {
        if (closed) return
        silence()
        output.release()
        ready = false
        closed = true
    }

    override fun unload() {
        if (closed) return
        silence()
        output.unload()
        ready = false
    }
}
