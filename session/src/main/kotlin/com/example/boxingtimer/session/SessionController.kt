package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

sealed interface SessionCommand {
    data object Start : SessionCommand
    data object Pause : SessionCommand
    data object Resume : SessionCommand
    data object Stop : SessionCommand
    data object Restart : SessionCommand
    data class AcknowledgeCompletion(val expected: SessionGuard, val controllerOwner: String) : SessionCommand
    data class Configure(val config: TrainingConfig, val volume: Float = 0.7f) : SessionCommand
    data class SelectRoutine(val routine: Routine) : SessionCommand
    data class SetVolume(val volume: Float) : SessionCommand
}

class CommandRequest internal constructor(
    internal val owner: String,
    val sequence: Long,
    val command: SessionCommand,
)

data class SessionState(
    val initialized: Boolean = false,
    val config: TrainingConfig = TrainingConfig(),
    val volume: Float = 0.7f,
    val training: TrainingSnapshot? = null,
    val pauseSaved: Boolean = false,
    val audioEpoch: AudioEpoch? = null,
    val error: String? = null,
    val closed: Boolean = false,
    val revision: Long = 0,
    val sampledAtMillis: Long = 0,
    val routine: RoutineReference? = null,
    val controllerOwner: String = "",
    val errorKind: SessionMessageKind = SessionMessageKind.ATTENTION,
    val sounds: SoundProfile = SoundProfile(),
)
data class CommandOutcome(val accepted: Boolean, val state: SessionState)

/**
 * Único dueño del motor. El mutex serializa controles, ticks, almacenamiento y audio.
 * Una operación aceptada termina aunque se cancele el consumidor de la respuesta.
 * No mantiene bloqueos de CPU ni constituye un servicio de Android.
 */
class SessionController(
    private val clock: MonotonicClock,
    private val store: SessionStore,
    private val audio: SessionAudio,
    private val scope: CoroutineScope,
    private val automaticTicks: Boolean = true,
    val diagnostics: AudioDiagnostics = AudioDiagnostics { clock.nowMillis() },
    private val completionCleanupFinished: () -> Boolean = { true },
    private val nextSounds: suspend () -> SoundProfile = { SoundProfile() },
) {
    private val mutex = Mutex()
    private val owner = UUID.randomUUID().toString()
    private val sequence = AtomicLong()
    private var lastSequence = 0L
    private var stored = StoredTraining()
    private var engine: TrainingEngine? = null
    private var snapshot: TrainingSnapshot? = null
    private var identity = ""
    private var generation = 0L
    private var epoch: AudioEpoch? = null
    private var ticker: Job? = null
    private var initialized = false
    private var pauseSaved = false
    private var audioWarning: String? = null
    private var audioWarningKind = SessionMessageKind.ATTENTION
    private var closed = false
    private var revision = 0L
    private var sampledAt = 0L
    private val mutableState = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    fun request(command: SessionCommand) = CommandRequest(owner, sequence.incrementAndGet(), command)

    suspend fun initialize(): SessionState = mutex.withLock {
        withContext(NonCancellable) {
            try { load() } catch (e: Exception) { publish("No se pudo leer la sesión: ${e.message}") }
            state.value
        }
    }

    suspend fun execute(command: SessionCommand): CommandOutcome = mutex.withLock {
        withContext(NonCancellable) { handle(request(command)) }
    }

    /** Reenviar el mismo ticket es inocuo. Tickets de otro controlador o antiguos se rechazan. */
    suspend fun execute(request: CommandRequest): CommandOutcome = mutex.withLock {
        withContext(NonCancellable) { handle(request) }
    }

    /** Valida la acción de notificación dentro del mismo bloqueo que aplica la orden. */
    suspend fun executeGuarded(command: SessionCommand, guard: SessionGuard): CommandOutcome = mutex.withLock {
        withContext(NonCancellable) {
            if (state.value.guard() != guard) CommandOutcome(false, state.value)
            else handle(request(command))
        }
    }

    suspend fun releaseIdleAudio() = mutex.withLock {
        if (snapshot?.status != SessionStatus.RUNNING) audio.unload()
    }

    /** Limpieza de propietario: la condición se comprueba después de cualquier orden ya aceptada. */
    suspend fun interruptIf(condition: () -> Boolean) = mutex.withLock {
        withContext(NonCancellable) {
            if (!closed && condition()) {
                diagnostics.record("SERVICE_OWNER_LOST")
                if (snapshot?.status == SessionStatus.RUNNING) {
                    revision++
                    try { pause(); publish() } catch (e: Exception) {
                        publish("Pausa conservada en memoria, pero no guardada: ${e.message}")
                    }
                }
                // Cerrar un servicio ya pausado no invalida sus controles de notificación.
                audio.unload()
            }
        }
    }

    private suspend fun handle(request: CommandRequest): CommandOutcome {
        val acknowledgement = request.command as? SessionCommand.AcknowledgeCompletion
        if (acknowledgement != null && (acknowledgement.controllerOwner != owner || acknowledgement.expected != state.value.guard() ||
            snapshot?.status != SessionStatus.COMPLETED || !completionCleanupFinished())) {
            return CommandOutcome(false, state.value)
        }
        if (closed || request.owner != owner || request.sequence <= lastSequence) {
            return CommandOutcome(false, state.value)
        }
        lastSequence = request.sequence
        revision++
        return try {
            load()
            publish()
            val accepted = when (val command = request.command) {
                SessionCommand.Start -> start()
                SessionCommand.Pause -> { diagnostics.record("PAUSE_MANUAL"); pause(); true }
                SessionCommand.Resume -> resume()
                SessionCommand.Stop -> stop()
                SessionCommand.Restart -> restart()
                is SessionCommand.AcknowledgeCompletion -> {
                    // La limpieza externa ya terminó. No tocar audio, almacenamiento ni identidad.
                    snapshot = engine!!.reset().snapshot
                    sampledAt = clock.nowMillis()
                    epoch = null
                    true
                }
                is SessionCommand.Configure -> {
                    if (snapshot?.status in listOf(SessionStatus.RUNNING, SessionStatus.PAUSED)) {
                        publish("Detén la sesión antes de cambiar el entrenamiento")
                        false
                    } else {
                        persist(StoredTraining(command.config, command.volume))
                        engine = null; snapshot = null; pauseSaved = false
                        true
                    }
                }
                is SessionCommand.SelectRoutine -> {
                    if (snapshot?.status in listOf(SessionStatus.RUNNING, SessionStatus.PAUSED)) {
                        publish("Detén la sesión antes de usar otra rutina")
                        false
                    } else {
                        command.routine.validate()
                        persist(stored.copy(config = command.routine.config.copy(), pause = null,
                            routine = command.routine.reference.copy()))
                        engine = null; snapshot = null; pauseSaved = false
                        true
                    }
                }
                is SessionCommand.SetVolume -> {
                    persist(stored.copy(volume = command.volume))
                    // La secuencia que ya sonaba también debe obedecer al cambio de volumen.
                    audio.silence()
                    if (snapshot?.status == SessionStatus.RUNNING) {
                        activateAudio()
                        scheduleTicks()
                    }
                    true
                }
            }
            publish(state.value.error, state.value.errorKind)
            CommandOutcome(accepted, state.value)
        } catch (e: Exception) {
            diagnostics.record("CONTROLLER_EXCEPTION")
            quiesce()
            publish("Operación pendiente: ${e.message}")
            CommandOutcome(false, state.value)
        }
    }

    private suspend fun load() {
        if (initialized || closed) return
        stored = store.read().also { it.validate() }
        stored.pause?.let {
            identity = it.identity
            engine = TrainingEngine.restorePaused(it.checkpoint, clock)
            snapshot = engine!!.poll().snapshot
            sampledAt = clock.nowMillis()
            pauseSaved = true
        }
        initialized = true
        publish()
    }

    private suspend fun persist(value: StoredTraining) {
        value.validate()
        store.write(value)
        stored = value
    }

    private suspend fun prepareAudio(profile: SoundProfile = stored.sounds) {
        audio.silence()
        audio.configure(profile)
        check(audio.prepare()) { "No se pudieron cargar los sonidos. Puedes volver a intentarlo" }
    }

    private suspend fun start(): Boolean {
        if (snapshot?.status in listOf(SessionStatus.RUNNING, SessionStatus.PAUSED)) return false
        val profile = nextSounds().also { it.validate() }
        prepareAudio(profile)
        audioWarning = null
        persist(stored.copy(pause = null, sounds = profile))
        engine = TrainingEngine(stored.config, clock)
        identity = UUID.randomUUID().toString()
        pauseSaved = false
        activateAudio()
        deliver(engine!!.start())
        scheduleTicks()
        return true
    }

    private suspend fun pause() {
        quiesce()
        val current = engine ?: return
        if (snapshot?.status == SessionStatus.PAUSED) {
            persist(stored.copy(pause = SavedPause(identity, current.pausedCheckpoint())))
            pauseSaved = true
        } else {
            persist(stored.copy(pause = null))
            pauseSaved = false
        }
    }

    private suspend fun resume(): Boolean {
        if (snapshot?.status != SessionStatus.PAUSED) return false
        prepareAudio()
        audioWarning = null
        // Primero retirar la pausa durable: un proceso muerto en ejecución nunca restaura un punto viejo.
        persist(stored.copy(pause = null))
        pauseSaved = false
        activateAudio()
        snapshot = engine!!.resume().snapshot
        sampledAt = clock.nowMillis()
        scheduleTicks()
        return true
    }

    private suspend fun stop(): Boolean {
        quiesce()
        audioWarning = null
        persist(stored.copy(pause = null))
        pauseSaved = false
        engine?.let { snapshot = it.stop().snapshot }
        return true
    }

    private suspend fun restart(): Boolean {
        if (engine == null) return start()
        pause() // Si falla cargar el audio, el entrenamiento anterior queda recuperable y pausado.
        val profile = nextSounds().also { it.validate() }
        prepareAudio(profile)
        audioWarning = null
        persist(stored.copy(pause = null, sounds = profile))
        pauseSaved = false
        identity = UUID.randomUUID().toString()
        activateAudio()
        deliver(engine!!.restart())
        scheduleTicks()
        return true
    }

    private fun activateAudio() {
        epoch = AudioEpoch(identity, ++generation)
        audio.activate(epoch!!)
    }

    private fun quiesce() {
        ticker?.cancel(); ticker = null
        epoch = null
        audio.silence()
        if (snapshot?.status == SessionStatus.RUNNING) {
            snapshot = engine!!.pause().snapshot
            sampledAt = clock.nowMillis()
            pauseSaved = false
        }
        publish()
    }

    private suspend fun deliver(update: EngineUpdate) {
        snapshot = update.snapshot
        sampledAt = clock.nowMillis()
        for (cue in update.cues) {
            val active = epoch ?: break
            val result = audio.play(active, cue, stored.volume)
            diagnostics.record("CUE_${cue.id.kind}_$result", active.generation)
            when (result) {
                AudioResult.SERVICE_LOST -> { diagnostics.record("PAUSE_SERVICE_LOST"); pause(); publish("Servicio no disponible. Sesión pausada."); return }
                AudioResult.NO_FOCUS, AudioResult.NOT_READY, AudioResult.FAILED, AudioResult.UNAVAILABLE, AudioResult.EXPIRED -> {
                    audioWarningKind = SessionMessageKind.ATTENTION
                    audioWarning = if (result == AudioResult.UNAVAILABLE)
                        "Audio no disponible durante esta sesión."
                    else if (snapshot?.status == SessionStatus.COMPLETED)
                        "El entrenamiento terminó; no se pudo reproducir el aviso final."
                    else "Se omitió un aviso de audio."
                }
                else -> Unit
            }
        }
        if (snapshot?.status == SessionStatus.COMPLETED) {
            ticker?.cancel(); ticker = null
            // El backend libera el foco al terminar el sonido final, sin cortarlo aquí.
        }
        publish()
    }

    private fun scheduleTicks() {
        ticker?.cancel()
        val scheduledEpoch = epoch ?: return
        if (!automaticTicks || snapshot?.status != SessionStatus.RUNNING) return
        ticker = scope.launch {
            while (isActive) {
                delay(50)
                tick(scheduledEpoch)
            }
        }
    }

    /** Accesible para pruebas con reloj simulado; los ticks antiguos nunca afectan otra sesión. */
    suspend fun tick(expectedEpoch: AudioEpoch? = state.value.audioEpoch) = mutex.withLock {
        withContext(NonCancellable) {
            if (closed || epoch == null || epoch != expectedEpoch || snapshot?.status != SessionStatus.RUNNING) return@withContext
            try { deliver(engine!!.poll()) } catch (e: Exception) {
                diagnostics.record("TICK_EXCEPTION")
                quiesce()
                publish("No se pudo actualizar la sesión: ${e.message}")
            }
        }
    }

    /** Pérdida de foco o salida de pantalla: pausa explícita, nunca reanudación automática. */
    suspend fun interrupt(expectedEpoch: AudioEpoch?) = mutex.withLock {
        withContext(NonCancellable) {
            if (closed || epoch == null || epoch != expectedEpoch) return@withContext
            diagnostics.record("PAUSE_INTERRUPTION", expectedEpoch?.generation)
            revision++
            try { pause(); publish() } catch (e: Exception) {
                publish("Pausa conservada en memoria, pero no guardada: ${e.message}")
            }
        }
    }

    suspend fun audioInterrupted(expectedEpoch: AudioEpoch) = mutex.withLock {
        if (closed || epoch != expectedEpoch || snapshot?.status != SessionStatus.RUNNING) return@withLock
        // No sustituir una advertencia de audio importante por información de foco.
        if (audioWarning != null && audioWarningKind == SessionMessageKind.ATTENTION) return@withLock
        audioWarning = "Un aviso fue interrumpido por el foco de audio."
        audioWarningKind = SessionMessageKind.FOCUS_INFORMATION
        publish()
    }

    suspend fun close() = mutex.withLock {
        withContext(NonCancellable) {
            if (closed) return@withContext
            var problem: String? = null
            try { if (initialized) pause() } catch (e: Exception) { problem = "No se guardó la pausa: ${e.message}" }
            finally {
                ticker?.cancel(); ticker = null
                audio.close()
                closed = true
                revision++
                epoch = null
                publish(problem)
            }
        }
    }

    private fun publish(error: String? = null, kind: SessionMessageKind = SessionMessageKind.ATTENTION) {
        // Una información de foco no debe tapar un error ya publicado, ni en el siguiente tick.
        val important = state.value.takeIf {
            error == null && audioWarning != null && audioWarningKind == SessionMessageKind.FOCUS_INFORMATION &&
                it.error != null && it.errorKind == SessionMessageKind.ATTENTION
        }
        val message = error ?: important?.error ?: audioWarning
        val messageKind = if (error != null) kind else if (important != null) important.errorKind else audioWarningKind
        mutableState.value = SessionState(initialized, stored.config, stored.volume, snapshot,
            pauseSaved, epoch, message, closed, revision, sampledAt, stored.routine, owner, messageKind, stored.sounds)
    }
}
