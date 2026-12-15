package com.example.boxingtimer.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.example.boxingtimer.engine.SessionStatus

fun SessionState.canPreviewSounds(serviceAttached: Boolean): Boolean = initialized && !closed && !serviceAttached &&
    training?.status !in listOf(SessionStatus.RUNNING, SessionStatus.PAUSED)

interface PreviewOutput {
    fun prepare(clip: SoundClip, volume: Float, ready: () -> Unit, ended: () -> Unit, failed: () -> Unit)
    fun play(): Boolean
    fun stop()
}

data class SoundPreviewState(val sound: SoundChoice? = null, val loading: Boolean = false, val message: String? = null)

/** Generación propia, sin AudioEpoch, CueId, SessionCommand ni callbacks al entrenamiento. */
class SoundPreview(private val output: PreviewOutput, private val catalog: AvailableSounds = AvailableSounds(),
    private val allowed: () -> Boolean) {
    private var visible = false
    private var generation = 0L
    private val mutable = MutableStateFlow(SoundPreviewState())
    val state = mutable.asStateFlow()

    @Synchronized fun visible(value: Boolean) { visible = value; if (!value) stop() }
    @Synchronized fun stop() {
        generation++
        output.stop()
        mutable.value = SoundPreviewState()
    }
    @Synchronized fun play(choice: SoundChoice, volume: Float) {
        if (!catalog.contains(choice)) { stop(); mutable.value = SoundPreviewState(message = "El sonido no está disponible en esta compilación."); return }
        if (!visible || !allowed()) { stop(); mutable.value = SoundPreviewState(message = "La escucha previa requiere la pantalla Sonidos y ninguna sesión activa o pausada."); return }
        if (state.value.sound == choice) return // Doble pulsación sobre la misma muestra.
        stop()
        if (volume <= 0f) { mutable.value = SoundPreviewState(message = "El volumen del entrenamiento está silenciado."); return }
        val token = generation
        mutable.value = SoundPreviewState(choice, loading = true)
        try {
            output.prepare(choice.clip, volume, ready = {
                synchronized(this) {
                    if (token == generation && mutable.value.loading) {
                        if (!visible || !allowed()) stop()
                        else try {
                            if (output.play()) mutable.value = SoundPreviewState(choice)
                            else finish(token, "No se pudo reproducir la vista previa; el foco de audio puede estar ocupado.")
                        } catch (_: RuntimeException) { finish(token, "No se pudo reproducir la vista previa.") }
                    }
                }
            }, ended = { finish(token, null) }, failed = { finish(token, "La vista previa se interrumpió o no pudo cargarse.") })
        } catch (_: RuntimeException) { finish(token, "No se pudo preparar la vista previa.") }
    }
    @Synchronized private fun finish(token: Long, message: String?) {
        if (token != generation) return
        stop()
        mutable.value = SoundPreviewState(message = message)
    }
}
