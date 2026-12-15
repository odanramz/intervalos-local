package com.example.boxingtimer.audio

import android.content.Context
import android.media.*
import android.os.Handler
import android.os.Looper
import com.example.boxingtimer.session.SampleOutput
import com.example.boxingtimer.session.SoundClip
import com.example.boxingtimer.session.AudioEpoch
import com.example.boxingtimer.session.AudioResult
import com.example.boxingtimer.session.AudioDiagnostics
import com.example.boxingtimer.session.currentFocusLoss
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** Muestras cortas precargadas. No altera el volumen del sistema ni reproduce sin foco concedido. */
internal class SoundPoolOutput(
    context: Context,
    private val onFocusLost: (AudioEpoch) -> Unit,
    private val diagnostics: AudioDiagnostics,
    private val audioAllowed: () -> Boolean = { true },
    private val resources: SoundResources = SoundResources(context),
) : SampleOutput {
    private val context = context.applicationContext
    private val manager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private var pool: SoundPool? = null
    private val samples = mutableMapOf<SoundClip, Int>()
    private val loaded = mutableSetOf<Int>()
    private var focus: AudioFocusRequest? = null
    private var focusGeneration = 0L
    private var streamId = 0
    private var cleanup: Runnable? = null
    private var released = false
    private var broken = false

    override suspend fun load(): Boolean {
        val completion = CompletableDeferred<Boolean>()
        synchronized(lock) {
            check(!released)
            if (!broken && loaded.size == resources.ids.size) return true
            broken = false
            releasePool()
            val newPool = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attributes).build()
            pool = newPool
            newPool.setOnLoadCompleteListener { source, sampleId, status ->
                synchronized(lock) {
                    if (source === pool) {
                        if (status != 0) completion.complete(false)
                        else {
                            loaded.add(sampleId)
                            if (loaded.size == resources.ids.size) completion.complete(true)
                        }
                    }
                }
            }
            resources.ids.forEach { (clip, resource) ->
                val id = newPool.load(context, resource, 1)
                samples[clip] = id
                if (id == 0) completion.complete(false)
            }
        }
        val success = withTimeoutOrNull(5_000) { completion.await() } == true
        if (!success) synchronized(lock) { releasePool() }
        return success
    }

    override fun requestFocus(epoch: AudioEpoch): Boolean = synchronized(lock) {
        if (released || !audioAllowed()) return false
        if (focus != null) return true
        val generation = ++focusGeneration
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                val notify = synchronized(lock) {
                    diagnostics.record("FOCUS_CALLBACK", generation, change)
                    if (!currentFocusLoss(change, generation, focusGeneration, focus != null)) false
                    else { diagnostics.record("FOCUS_LOSS", generation, change); stopAndAbandonFocus(); true }
                }
                if (notify) onFocusLost(epoch)
            }, handler)
            .build()
        if (manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focus = request
            true
        } else { diagnostics.record("FOCUS_DENIED", generation); false }
    }

    override fun attempt(epoch: AudioEpoch, clip: SoundClip, volume: Float, current: () -> Boolean): AudioResult = synchronized(lock) {
        if (!audioAllowed()) return AudioResult.SERVICE_LOST
        if (released || broken || pool == null || samples[clip] == null) return AudioResult.UNAVAILABLE
        if (samples[clip] !in loaded) return AudioResult.NOT_READY
        if (!current()) return AudioResult.EXPIRED
        try {
        if (!requestFocus(epoch)) return AudioResult.NO_FOCUS
        if (!audioAllowed()) { stopAndAbandonFocus(); return AudioResult.SERVICE_LOST }
        if (!current()) { stopAndAbandonFocus(); return AudioResult.EXPIRED }
        // El mismo lock impide intercalar un callback entre la concesión y play.
        if (play(clip, volume)) AudioResult.PLAYED else {
            stopAndAbandonFocus(); AudioResult.FAILED
        }
        } catch (e: IllegalStateException) {
            broken = true
            stopAndAbandonFocus()
            AudioResult.UNAVAILABLE
        }
    }

    override fun play(clip: SoundClip, volume: Float): Boolean = synchronized(lock) {
        require(volume.isFinite() && volume in 0f..1f)
        if (released || focus == null || !audioAllowed()) return false
        val id = samples[clip] ?: return false
        if (id !in loaded) return false
        stopStream()
        val stream = pool?.play(id, volume, volume, 1, 0, 1f) ?: 0
        if (stream == 0) return false
        streamId = stream
        val generation = focusGeneration
        val task = Runnable {
            synchronized(lock) {
                if (streamId == stream && focusGeneration == generation) stopAndAbandonFocus()
            }
        }
        cleanup = task
        handler.postDelayed(task, clip.durationMillis + 100)
        true
    }

    override fun stopAndAbandonFocus() = synchronized(lock) {
        stopStream()
        val old = focus
        focus = null
        focusGeneration++
        if (old != null) manager.abandonAudioFocusRequest(old)
        Unit
    }

    private fun stopStream() {
        cleanup?.let { handler.removeCallbacks(it) }
        cleanup = null
        if (streamId != 0) pool?.stop(streamId)
        streamId = 0
    }

    private fun releasePool() {
        stopAndAbandonFocus()
        pool?.setOnLoadCompleteListener(null)
        pool?.release()
        pool = null
        samples.clear()
        loaded.clear()
    }

    override fun release() = synchronized(lock) {
        if (!released) {
            releasePool()
            released = true
        }
    }

    override fun unload() = synchronized(lock) { if (!released) releasePool() }
}
