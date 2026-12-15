package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class SessionGuard(val revision: Long, val session: Long?, val status: SessionStatus?, val phase: Phase?, val round: Long?)
fun SessionState.guard() = SessionGuard(revision, training?.sessionId, training?.status, training?.phase, training?.round)
data class NotificationAction(val token: String, val command: SessionCommand, val guard: SessionGuard)

/** Tokens opacos de este proceso. No se restaura una orden enviada antes de morir el proceso. */
class NotificationActions {
    private val issued = mutableMapOf<String, NotificationAction>()
    private var guard: SessionGuard? = null
    @Synchronized fun issue(command: SessionCommand, state: SessionState): NotificationAction {
        val current = state.guard()
        if (guard != current) { issued.clear(); guard = current }
        return issued.values.firstOrNull { it.command == command } ?: NotificationAction(
            UUID.randomUUID().toString(), command, current,
        ).also { issued[it.token] = it }
    }
    @Synchronized fun take(token: String?, state: SessionState): NotificationAction? {
        val action = issued.remove(token) ?: return null
        return action.takeIf { it.guard == state.guard() }
    }
}

data class TrainingNotification(
    val guard: SessionGuard,
    val title: String,
    val detail: String,
    val deadlineElapsedMillis: Long?,
    val toggle: NotificationAction?,
    val stop: NotificationAction?,
    val visual: NotificationVisual,
)

/** Progreso discreto sin otro reloj. La identidad de las acciones no depende del progreso. */
class NotificationProjection(private val actions: NotificationActions) {
    private var cached: TrainingNotification? = null
    private var publishedAtMillis = 0L
    fun project(state: SessionState): TrainingNotification? {
        val timer = state.training ?: return null
        if (timer.status !in listOf(SessionStatus.RUNNING, SessionStatus.PAUSED, SessionStatus.COMPLETED)) return null
        val progress = notificationProgress(state)
        cached?.takeIf { it.guard == state.guard() &&
            (it.visual.progressPercent == progress || state.sampledAtMillis - publishedAtMillis < 1_000L)
        }?.let { return it }
        val phase = when (timer.phase) {
            Phase.PREPARATION -> "Preparación"
            Phase.ROUND -> "Round"
            Phase.REST -> "Descanso"
            null -> "Finalizado"
        }
        val paused = timer.status == SessionStatus.PAUSED
        val completed = timer.status == SessionStatus.COMPLETED
        val remaining = timer.remainingSeconds
        val frozen = "%02d:%02d".format(remaining / 60, remaining % 60)
        return TrainingNotification(
            state.guard(), "Round ${timer.round ?: 1}",
            if (paused) "Pausado · $phase · $frozen" else phase,
            if (timer.status == SessionStatus.RUNNING) state.sampledAtMillis + timer.remainingMillis else null,
            if (completed) null else actions.issue(if (paused) SessionCommand.Resume else SessionCommand.Pause, state),
            if (completed) null else actions.issue(SessionCommand.Stop, state),
            NotificationVisual(
                phase = timer.phase,
                phaseLabel = if (paused) "Pausado · $phase" else phase,
                roundLabel = "Round ${timer.round ?: 1}" + (state.config.rounds?.let { " de $it" } ?: " · Sin límite"),
                routineName = state.routine?.name ?: "Entrenamiento",
                frozenTime = notificationTime(timer.remainingMillis),
                progressPercent = progress,
            ),
        ).also { cached = it; publishedAtMillis = state.sampledAtMillis }
    }
}

interface TrainingServicePort {
    /** Debe ocurrir antes de preparar audio, leer disco o iniciar el entrenamiento. */
    fun promote()
    fun show(notification: TrainingNotification)
    fun wake(needed: Boolean)
    fun end(keepPausedNotification: Boolean)
    fun error(message: String)
}

/** Política del servicio comprobable en JVM. No contiene otro motor ni genera ticks. */
class ForegroundSessionCoordinator(
    private val controller: SessionController,
    private val actions: NotificationActions,
    private val port: TrainingServicePort,
) {
    private val mutex = Mutex()
    private val projection = NotificationProjection(actions)
    private var lastNotification: TrainingNotification? = null
    @Volatile var attached: Boolean = false
        private set

    @Synchronized fun attach(): Boolean {
        if (attached) return true
        return try {
            port.promote()
            attached = true
            true
        } catch (e: RuntimeException) {
            port.error("Android no permitió iniciar el servicio: ${e.message}")
            port.wake(false)
            port.end(false)
            false
        }
    }

    suspend fun dispatch(token: String?): SessionGuard? = mutex.withLock {
        if (!attached) return null
        try {
            controller.initialize()
            val action = actions.take(token, controller.state.value)
            if (action != null) {
                if (action.command in listOf(SessionCommand.Start, SessionCommand.Resume, SessionCommand.Restart)) port.wake(true)
                val outcome = controller.executeGuarded(action.command, action.guard)
                if (action.command == SessionCommand.Stop && outcome.accepted) {
                    port.wake(false)
                    controller.releaseIdleAudio()
                    attached = false
                    port.end(false)
                    return null
                }
            }
            reflect()
        } catch (e: Exception) { fail(e); null }
    }

    /** Devuelve una marca solo si hay que dejar terminar el sonido final antes de liberar. */
    suspend fun refresh(): SessionGuard? = mutex.withLock {
        if (!attached) return null
        try { reflect() } catch (e: Exception) { fail(e); null }
    }

    private suspend fun reflect(): SessionGuard? {
        val state = controller.state.value
        if (!state.initialized) return null
        val notification = projection.project(state)
        if (notification != null && notification != lastNotification) {
            port.show(notification)
            lastNotification = notification
        }
        return when (state.training?.status) {
            SessionStatus.RUNNING -> { port.wake(true); null }
            SessionStatus.COMPLETED -> state.guard() // Cola de audio acotada por el servicio; no otra cuenta regresiva.
            else -> {
                port.wake(false)
                controller.releaseIdleAudio()
                attached = false
                port.end(state.training?.status == SessionStatus.PAUSED)
                null
            }
        }
    }

    suspend fun finish(expected: SessionGuard): Unit = mutex.withLock {
        if (!attached || controller.state.value.guard() != expected || expected.status != SessionStatus.COMPLETED) return@withLock
        port.wake(false)
        controller.releaseIdleAudio()
        attached = false
        port.end(false)
    }

    private suspend fun fail(e: Exception) {
        controller.interrupt(controller.state.value.audioEpoch)
        controller.releaseIdleAudio()
        port.error("Se pausó el entrenamiento por un error del servicio: ${e.message}")
        port.wake(false)
        attached = false
        port.end(false)
    }

    suspend fun destroyed(noOwner: () -> Boolean) = mutex.withLock {
        attached = false
        controller.interruptIf(noOwner)
        port.wake(false)
    }
}

/** Renovación acotada: caduca si el propietario deja de atender el entrenamiento. */
class WakeLease(private val acquire: (Long) -> Unit, private val release: () -> Unit) {
    private var renewedAt: Long? = null
    fun update(running: Boolean, now: Long) {
        if (!running) {
            if (renewedAt != null) release()
            renewedAt = null
        } else if (renewedAt == null || now - renewedAt!! >= 300_000) {
            acquire(600_000)
            renewedAt = now
        }
    }
}

fun notificationVisible(api: Int, permissionGranted: Boolean, appEnabled: Boolean, channelEnabled: Boolean): Boolean =
    (api < 33 || permissionGranted) && appEnabled && channelEnabled
