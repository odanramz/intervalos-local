package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*

/** Presentación pura: nunca adelanta una transición ni modifica el motor. */
data class TrainingPresentation(
    val status: String, val phase: String, val round: String, val time: String,
    val phaseKind: Phase?, val warning: Boolean,
    val primary: SessionCommand, val secondary: SessionCommand,
    val primaryLabel: String, val secondaryLabel: String,
    val primaryEnabled: Boolean, val secondaryEnabled: Boolean, val canConfigure: Boolean,
    val completed: Boolean = false,
)

fun SessionState.trainingPresentation(busy: Boolean = false, serviceAttached: Boolean = false): TrainingPresentation {
    val timer = training
    val running = timer?.status == SessionStatus.RUNNING
    val paused = timer?.status == SessionStatus.PAUSED
    val completed = timer?.status == SessionStatus.COMPLETED
    val active = running || paused
    val phase = if (active) timer?.phase else null
    val seconds = if (active) timer!!.remainingSeconds else 0L
    val alerts = when (phase) {
        Phase.PREPARATION -> config.preparationAlerts
        Phase.ROUND -> config.roundAlerts
        Phase.REST -> config.restAlerts
        null -> null
    }
    val enabled = initialized && !closed && !busy
    return TrainingPresentation(
        when { !initialized -> "Cargando"; paused -> "Pausado"; running -> "En ejecución"; completed -> "Finalizado"; else -> "Listo" },
        when (phase) { Phase.PREPARATION -> "Preparación"; Phase.ROUND -> "Round"; Phase.REST -> "Descanso"; null -> "Entrenamiento" },
        "Round ${if (active || completed) timer?.round ?: 1 else 1} " + (config.rounds?.let { "de $it" } ?: "· Sin límite"),
        "%02d:%02d".format(seconds / 60, seconds % 60), phase,
        running && alerts?.warningEnabled == true && seconds in 1..alerts.warningSeconds.toLong(),
        if (completed) SessionCommand.AcknowledgeCompletion(guard(),controllerOwner) else if (active) SessionCommand.Stop else SessionCommand.Start,
        if (paused) SessionCommand.Resume else SessionCommand.Pause,
        if (completed) "Ver resumen" else if (active) "Detener" else "Iniciar", if (paused) "Reanudar" else "Pausar",
        enabled && !(completed && serviceAttached), enabled && active, enabled && !active, completed,
    )
}
