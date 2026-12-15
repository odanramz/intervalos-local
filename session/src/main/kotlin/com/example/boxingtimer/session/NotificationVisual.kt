package com.example.boxingtimer.session

import com.example.boxingtimer.engine.Phase
import com.example.boxingtimer.engine.SessionStatus
import java.util.Locale

/** Solo datos de presentación; no consulta el catálogo ni altera el estado de la sesión. */
data class NotificationVisual(
    val phase: Phase?,
    val phaseLabel: String,
    val roundLabel: String,
    val routineName: String,
    val frozenTime: String,
    val progressPercent: Int,
)

internal fun notificationProgress(state: SessionState): Int {
    val timer = state.training ?: return 0
    if (timer.status == SessionStatus.COMPLETED) return 100
    val duration = when (timer.phase) {
        Phase.PREPARATION -> state.config.preparationSeconds
        Phase.ROUND -> state.config.roundSeconds
        Phase.REST -> state.config.restSeconds
        null -> return 0
    } * 1_000L
    if (duration == 0L) return 0
    // Long: duraciones de hasta 24 h por fase, sin desbordar al multiplicar.
    val elapsed = duration - timer.remainingMillis.coerceIn(0, duration)
    return ((elapsed * 10 / duration) * 10).toInt()
}

internal fun notificationTime(millis: Long): String {
    val safe = millis.coerceAtLeast(0)
    val seconds = safe / 1_000 + if (safe % 1_000 == 0L) 0 else 1
    return if (seconds < 3_600) String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
}

/** Solo fallos recuperables de presentación. Un fallo de la alternativa se propaga al servicio. */
class NotificationFallbackPublisher(
    private val recoverable: (RuntimeException) -> Boolean,
    private val diagnostic: (RuntimeException) -> Unit,
) {
    private var standardOnly = false

    @Synchronized fun publish(custom: () -> Unit, standard: () -> Unit) {
        if (!standardOnly) {
            try {
                custom()
                return
            } catch (error: RuntimeException) {
                if (!recoverable(error)) throw error
                standardOnly = true // No repetir un diseño roto en cada actualización de progreso.
                diagnostic(error)
            }
        }
        standard()
    }
}
