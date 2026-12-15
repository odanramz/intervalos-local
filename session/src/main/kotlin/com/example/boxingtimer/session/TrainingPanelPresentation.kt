package com.example.boxingtimer.session

import com.example.boxingtimer.engine.Phase
import java.util.Locale

/** Proyección exclusivamente visual de la configuración aplicada y el estado existente. */
data class TrainingPanelPresentation(
    val summary: Boolean, val rounds: String, val roundsDescription: String,
    val roundTime: String, val restTime: String, val preparationTime: String,
    val warningTime: String, val totalTime: String, val heading: String, val context: String,
)

fun trainingDuration(seconds: Long): String = if (seconds >= 3600)
    String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
else String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)

fun SessionState.trainingPanel(): TrainingPanelPresentation {
    val ui=trainingPresentation()
    val current=training?.round ?: 1
    return TrainingPanelPresentation(
        ui.status == "Listo" || ui.status == "Cargando",
        config.rounds?.let { String.format(Locale.ROOT,"%02d",it) } ?: "∞",
        config.rounds?.let { "$it rounds" } ?: "Rounds ilimitados",
        trainingDuration(config.roundSeconds.toLong()), trainingDuration(config.restSeconds.toLong()),
        trainingDuration(config.preparationSeconds.toLong()),
        if(config.roundAlerts.warningEnabled) trainingDuration(config.roundAlerts.warningSeconds.toLong()) else "Desactivada",
        config.totalMillis?.let { trainingDuration(it/1000) } ?: "Indefinida",
        when(ui.phaseKind) {
            Phase.PREPARATION -> "PREPARACIÓN"
            Phase.ROUND -> "ROUND $current"
            Phase.REST -> "DESCANSO"
            null -> ui.status
        },
        when(ui.phaseKind) {
            Phase.ROUND -> config.rounds?.let { "$current de $it" } ?: "Rounds ilimitados"
            Phase.REST -> "Antes del Round ${current+1}"
            else -> ""
        },
    )
}
