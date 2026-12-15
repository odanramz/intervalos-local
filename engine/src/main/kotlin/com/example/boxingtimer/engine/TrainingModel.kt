package com.example.boxingtimer.engine

/** Debe avanzar de forma monotónica e incluir la suspensión del teléfono. */
fun interface MonotonicClock {
    fun nowMillis(): Long
}

enum class SessionStatus { READY, RUNNING, PAUSED, STOPPED, COMPLETED }
enum class Phase { PREPARATION, ROUND, REST }
enum class CueKind { PHASE_START, WARNING, COUNTDOWN, FINISHED }

data class PhaseAlerts(
    val warningEnabled: Boolean = true,
    val warningSeconds: Int = 10,
    val countdownEnabled: Boolean = true,
    val transitionEnabled: Boolean = true,
) {
    init { require(warningSeconds in 1..86_400) }
}

data class TrainingConfig(
    val preparationSeconds: Int = 15,
    val roundSeconds: Int = 180,
    val restSeconds: Int = 60,
    /** null representa rounds infinitos. No hay descanso después del último round. */
    val rounds: Int? = 3,
    val preparationAlerts: PhaseAlerts = PhaseAlerts(),
    val roundAlerts: PhaseAlerts = PhaseAlerts(),
    val restAlerts: PhaseAlerts = PhaseAlerts(),
    val finishSoundEnabled: Boolean = true,
) {
    init {
        require(preparationSeconds in 0..86_400)
        require(roundSeconds in 1..86_400)
        require(restSeconds in 0..86_400)
        require(rounds == null || rounds in 1..9_999)
    }

    internal val preparationMillis get() = preparationSeconds * 1_000L
    internal val roundMillis get() = roundSeconds * 1_000L
    internal val restMillis get() = restSeconds * 1_000L
    val totalMillis: Long? get() = rounds?.let {
        preparationMillis + it * roundMillis + (it - 1L) * restMillis
    }

    internal fun alerts(phase: Phase) = when (phase) {
        Phase.PREPARATION -> preparationAlerts
        Phase.ROUND -> roundAlerts
        Phase.REST -> restAlerts
    }
}

data class TrainingSnapshot(
    val sessionId: Long,
    val status: SessionStatus,
    val phase: Phase?,
    /** Round próximo durante preparación; round terminado durante descanso. */
    val round: Long?,
    val remainingMillis: Long,
    val activeElapsedMillis: Long,
    val totalMillis: Long?,
) {
    /** Redondeo hacia arriba: solo muestra cero cuando realmente termina la fase. */
    val remainingSeconds: Long get() = (remainingMillis + 999L) / 1_000L
}

data class CueId(
    val sessionId: Long,
    val phaseIndex: Long,
    val kind: CueKind,
    val countdownSecond: Int? = null,
)

/** Orden lógica para el futuro reproductor. Este módulo no produce audio. */
data class TrainingCue(
    val id: CueId,
    val phase: Phase?,
    val round: Long?,
    val scheduledElapsedMillis: Long,
    val observedAtMillis: Long,
    val latenessMillis: Long,
) {
    val beepCount: Int get() = when (id.kind) {
        CueKind.WARNING -> 3
        CueKind.COUNTDOWN -> 1
        else -> 0 // Sonido propio de transición/finalización, todavía sin recurso de audio.
    }
}

data class EngineUpdate(val snapshot: TrainingSnapshot, val cues: List<TrainingCue>)

/** Punto de recuperación pausado. El cursor incluye avisos emitidos, descartados o silenciados. */
data class PausedCheckpoint(
    val config: TrainingConfig,
    val sessionId: Long,
    val activeElapsedMillis: Long,
    val consumedThroughMillis: Long,
    val phase: Phase,
    val round: Long,
    val remainingMillis: Long,
    val cueGraceMillis: Long = 250,
)
