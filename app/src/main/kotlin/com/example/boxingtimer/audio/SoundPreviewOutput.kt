package com.example.boxingtimer.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.boxingtimer.session.PreviewOutput
import com.example.boxingtimer.session.SoundClip

/** Salida exclusiva de escucha previa: ninguna referencia al motor, AudioEpoch o SoundPoolOutput. */
internal class SoundPreviewOutput(context: Context, private val resources: SoundResources = SoundResources(context)) : PreviewOutput {
    private val context = context.applicationContext
    private val manager = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var pool: SoundPool? = null
    private var sample = 0
    private var volume = 0f
    private var duration = 0L
    private var focus: AudioFocusRequest? = null
    private var ended: (() -> Unit)? = null
    private var failed: (() -> Unit)? = null
    private var completion: Runnable? = null
    @Volatile private var generation = 0L

    // SoundPreview serializa prepare/play/stop. Callbacks entregados fuera del bloqueo nativo.
    override fun prepare(clip: SoundClip, volume: Float, ready: () -> Unit, ended: () -> Unit, failed: () -> Unit) {
        val resource = requireNotNull(resources.ids[clip]) { "Muestra no disponible en esta compilación" }
        val token = ++generation
        this.volume = volume; duration = clip.durationMillis; this.ended = ended; this.failed = failed
        val output = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(attributes).build()
        pool = output
        output.setOnLoadCompleteListener { _, _, status ->
            handler.post { if (token == generation) { if (status == 0) ready() else failed() } }
        }
        sample = output.load(context, resource, 1)
        check(sample != 0) { "No se pudo cargar la muestra" }
    }
    override fun play(): Boolean {
        val output = pool ?: return false
        val token = generation
        val onFailure = failed
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes).setAcceptsDelayedFocusGain(false).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (change in -3..-1 && token == generation) onFailure?.invoke()
            }, handler).build()
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focus = request
        if (output.play(sample, volume, volume, 1, 0, 1f) == 0) return false
        val onEnded = ended
        // Limpieza única acotada por la muestra (máximo 4600 ms), nunca un tick del entrenamiento.
        completion = Runnable { if (token == generation) onEnded?.invoke() }.also { handler.postDelayed(it, duration + 100) }
        return true
    }
    override fun stop() {
        generation++
        completion?.let { handler.removeCallbacks(it) }; completion = null
        val output = pool; pool = null; sample = 0; ended = null; failed = null
        val old = focus; focus = null
        try {
            output?.setOnLoadCompleteListener(null)
            output?.release()
        } catch (e: RuntimeException) { Log.w("SoundPreview", "No se pudo liberar la muestra", e) }
        finally {
            if (old != null) try { manager.abandonAudioFocusRequest(old) }
            catch (e: RuntimeException) { Log.w("SoundPreview", "No se pudo liberar el foco de vista previa", e) }
        }
    }
}
