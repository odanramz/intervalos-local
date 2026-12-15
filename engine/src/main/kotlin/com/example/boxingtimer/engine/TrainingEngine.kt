package com.example.boxingtimer.engine

/**
 * Máquina de estados sin dependencias de Android, hilos propios ni temporizadores del sistema.
 * El propietario llama poll() y despacha sus eventos en un único flujo serializado.
 * Los métodos están sincronizados para proteger el estado; no ordenan entregas externas.
 * Cada instancia representa una sesión. El futuro servicio será su único propietario.
 */
class TrainingEngine(
    val config: TrainingConfig,
    private val clock: MonotonicClock,
    /** Descarta avisos antiguos; nunca reproduce en ráfaga lo ocurrido durante una suspensión. */
    val cueGraceMillis: Long = 250,
) {
    init { require(cueGraceMillis in 0..999) }

    private var status = SessionStatus.READY
    private var sessionId = 0L
    private var anchorMillis = 0L
    private var elapsedAtAnchor = 0L
    private var elapsedMillis = 0L
    private var eventCursor = -1L
    private var lastClockMillis = -1L

    @Synchronized
    fun start(): EngineUpdate {
        val now = readClock()
        if (status != SessionStatus.READY) return result()
        return startAt(now)
    }

    @Synchronized
    fun poll(): EngineUpdate = update(readClock(), emit = true)

    @Synchronized
    fun pause(): EngineUpdate {
        val now = readClock()
        update(now, emit = false)
        if (status == SessionStatus.RUNNING) status = SessionStatus.PAUSED
        return result()
    }

    @Synchronized
    fun resume(): EngineUpdate {
        val now = readClock()
        if (status == SessionStatus.PAUSED) {
            anchorMillis = now
            elapsedAtAnchor = elapsedMillis
            status = SessionStatus.RUNNING
        }
        return result()
    }

    @Synchronized
    fun stop(): EngineUpdate {
        update(readClock(), emit = false)
        if (status == SessionStatus.RUNNING || status == SessionStatus.PAUSED) {
            status = SessionStatus.STOPPED
        }
        return result()
    }

    /** Vuelve a preparado, sin iniciar ni emitir sonidos. Conserva la configuración. */
    @Synchronized
    fun reset(): EngineUpdate {
        readClock()
        resetState()
        return result()
    }

    /** Reinicio explícito: nueva sesión, preparación completa y nuevos identificadores. */
    @Synchronized
    fun restart(): EngineUpdate {
        val now = readClock()
        resetState()
        return startAt(now)
    }

    /** No consulta el reloj ni modifica las reglas de ejecución. Solo admite una pausa estable. */
    @Synchronized
    fun pausedCheckpoint(): PausedCheckpoint {
        check(status == SessionStatus.PAUSED) { "Solo se puede guardar una sesión pausada" }
        val snapshot = result().snapshot
        return PausedCheckpoint(config, sessionId, elapsedMillis, eventCursor,
            snapshot.phase!!, snapshot.round!!, snapshot.remainingMillis, cueGraceMillis)
    }

    companion object {
        /** Restaura en pausa, sin sonido, con un reloj nuevo (incluso tras reiniciar el teléfono). */
        fun restorePaused(checkpoint: PausedCheckpoint, clock: MonotonicClock): TrainingEngine {
            require(checkpoint.sessionId in 1 until Long.MAX_VALUE)
            require(checkpoint.activeElapsedMillis >= 0)
            require(checkpoint.consumedThroughMillis == checkpoint.activeElapsedMillis)
            checkpoint.config.totalMillis?.let { require(checkpoint.activeElapsedMillis < it) }
            val engine = TrainingEngine(checkpoint.config, clock, checkpoint.cueGraceMillis)
            val position = engine.position(checkpoint.activeElapsedMillis)
            require(position.phase == checkpoint.phase && position.round == checkpoint.round)
            require(position.duration - position.offset == checkpoint.remainingMillis)
            engine.sessionId = checkpoint.sessionId
            engine.elapsedMillis = checkpoint.activeElapsedMillis
            engine.elapsedAtAnchor = checkpoint.activeElapsedMillis
            engine.eventCursor = checkpoint.consumedThroughMillis
            engine.status = SessionStatus.PAUSED
            return engine
        }
    }

    private fun startAt(now: Long): EngineUpdate {
        sessionId = Math.incrementExact(sessionId)
        anchorMillis = now
        elapsedAtAnchor = 0L
        elapsedMillis = 0L
        eventCursor = -1L
        status = SessionStatus.RUNNING
        return update(now, emit = true)
    }

    private fun resetState() {
        status = SessionStatus.READY
        elapsedMillis = 0L
        elapsedAtAnchor = 0L
        eventCursor = -1L
    }

    private fun readClock(): Long {
        val now = clock.nowMillis()
        check(now >= 0 && now >= lastClockMillis) { "El reloj debe ser monotónico y no negativo" }
        lastClockMillis = now
        return now
    }

    private fun update(now: Long, emit: Boolean): EngineUpdate {
        if (status != SessionStatus.RUNNING) return result()
        val rawElapsed = Math.addExact(elapsedAtAnchor, now - anchorMillis)
        val total = config.totalMillis
        elapsedMillis = if (total != null) minOf(rawElapsed, total) else rawElapsed
        val candidates = if (total != null && rawElapsed >= total) {
            status = SessionStatus.COMPLETED
            if (config.finishSoundEnabled) listOf(
                Candidate(total, CueKind.FINISHED, null, config.rounds!!.toLong(),
                    config.rounds.toLong() * 2, priority = 3),
            ) else emptyList()
        } else {
            candidates(position(elapsedMillis))
        }
        val cues = if (emit) candidates
            .filter { it.at > eventCursor && it.at <= rawElapsed && rawElapsed - it.at <= cueGraceMillis }
            .groupBy { it.at }
            .values.map { atSameTime -> atSameTime.maxBy { it.priority } }
            .sortedBy { it.at }
            .map {
                TrainingCue(
                    CueId(sessionId, it.phaseIndex, it.kind, it.second), it.phase, it.round,
                    it.at, now, rawElapsed - it.at,
                )
            } else emptyList()
        // También se consumen eventos silenciados por un control o descartados por retraso.
        eventCursor = rawElapsed
        return result(cues)
    }

    private data class Position(
        val phase: Phase,
        val round: Long,
        val index: Long,
        val start: Long,
        val duration: Long,
        val offset: Long,
    )

    /** Cálculo O(1): incluso millones de rounds omitidos no requieren un bucle de recuperación. */
    private fun position(elapsed: Long): Position {
        if (elapsed < config.preparationMillis) {
            return Position(Phase.PREPARATION, 1, 0, 0, config.preparationMillis, elapsed)
        }
        val sincePreparation = elapsed - config.preparationMillis
        val cycleMillis = config.roundMillis + config.restMillis
        val completedCycles = sincePreparation / cycleMillis
        val offset = sincePreparation % cycleMillis
        val round = completedCycles + 1
        val cycleStart = elapsed - offset
        return if (offset < config.roundMillis) {
            Position(Phase.ROUND, round, round * 2 - 1, cycleStart, config.roundMillis, offset)
        } else {
            Position(Phase.REST, round, round * 2, cycleStart + config.roundMillis,
                config.restMillis, offset - config.roundMillis)
        }
    }

    private data class Candidate(
        val at: Long,
        val kind: CueKind,
        val phase: Phase?,
        val round: Long?,
        val phaseIndex: Long,
        val second: Int? = null,
        val priority: Int,
    )

    private fun candidates(position: Position): List<Candidate> = buildList {
        val alerts = config.alerts(position.phase)
        fun addCue(offset: Long, kind: CueKind, priority: Int, second: Int? = null) {
            // Se suma un offset pequeño, en vez de construir un deadline que podría desbordar.
            if (position.start <= Long.MAX_VALUE - offset) {
                add(Candidate(position.start + offset, kind, position.phase, position.round,
                    position.index, second, priority))
            }
        }
        if (alerts.transitionEnabled) addCue(0, CueKind.PHASE_START, 3)
        val warningMillis = alerts.warningSeconds * 1_000L
        if (alerts.warningEnabled && warningMillis <= position.duration) {
            addCue(position.duration - warningMillis, CueKind.WARNING, 1)
        }
        if (alerts.countdownEnabled) {
            for (second in 3 downTo 1) {
                if (second * 1_000L <= position.duration) {
                    addCue(position.duration - second * 1_000L, CueKind.COUNTDOWN, 2, second)
                }
            }
        }
    }

    private fun result(cues: List<TrainingCue> = emptyList()): EngineUpdate {
        val position = if (status == SessionStatus.READY || status == SessionStatus.COMPLETED) null
            else position(elapsedMillis)
        return EngineUpdate(
            TrainingSnapshot(
                sessionId, status, position?.phase,
                position?.round ?: if (status == SessionStatus.COMPLETED) config.rounds?.toLong() else null,
                position?.let { it.duration - it.offset } ?: 0,
                elapsedMillis, config.totalMillis,
            ), cues,
        )
    }
}
