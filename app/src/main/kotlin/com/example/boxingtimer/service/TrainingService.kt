package com.example.boxingtimer.service

import android.app.Service
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import com.example.boxingtimer.BoxingTimerApplication
import com.example.boxingtimer.session.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.channels.Channel
import java.util.UUID

class TrainingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val owner = UUID.randomUUID().toString()
    private val runtime get() = (application as BoxingTimerApplication).sessions
    private lateinit var notifications: TrainingNotifications
    private lateinit var coordinator: ForegroundSessionCoordinator
    private lateinit var lease: WakeLease
    private lateinit var wakeLock: PowerManager.WakeLock
    private var observer: Job? = null
    private var finishing: Job? = null
    private var finishGuard: SessionGuard? = null
    @Volatile private var latestStartId = 0
    @Volatile private var processingStartId = 0
    @Volatile private var destroyed = false
    private val commands = Channel<Pair<Int, String?>>(Channel.UNLIMITED)
    @Volatile private var lastNotification: TrainingNotification? = null
    private var receiverRegistered = false
    private val clockChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            lastNotification?.let { notifications.show(it) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        notifications = TrainingNotifications(this)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:training")
            .apply { setReferenceCounted(false) }
        lease = WakeLease({ timeout -> wakeLock.acquire(timeout) }, { if (wakeLock.isHeld) wakeLock.release() })
        coordinator = ForegroundSessionCoordinator(runtime.controller, runtime.notificationActions, object : TrainingServicePort {
            override fun promote() {
                check(!destroyed) { "El servicio ya terminó" }
                notifications.channel()
                val notification = notifications.bootstrap()
                when {
                    Build.VERSION.SDK_INT >= 34 -> startForeground(TrainingNotifications.ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                    Build.VERSION.SDK_INT >= 29 -> startForeground(TrainingNotifications.ID, notification, 0)
                    else -> startForeground(TrainingNotifications.ID, notification)
                }
                runtime.attachService(owner)
                if (!notifications.permitted()) runtime.reportService("Notificaciones desactivadas: Android puede ocultar los controles fuera de la aplicación.")
            }
            override fun show(notification: TrainingNotification) {
                if (!runtime.ownsService(owner)) return
                lastNotification = notification
                notifications.show(notification)
            }
            override fun wake(needed: Boolean) = synchronized(lease) { lease.update(needed && !destroyed && runtime.ownsService(owner), SystemClock.elapsedRealtime()) }
            override fun end(keepPausedNotification: Boolean) {
                if (processingStartId != latestStartId || !runtime.ownsService(owner)) return
                runtime.detachService(owner)
                stopForeground(if (keepPausedNotification) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
                stopSelfResult(processingStartId)
            }
            override fun error(message: String) { runtime.reportService(message) }
        })
        val filter = IntentFilter(Intent.ACTION_TIME_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(clockChanged, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(clockChanged, filter)
        receiverRegistered = true
        serviceScope.launch {
            for ((id, token) in commands) {
                processingStartId = id
                if (destroyed || !coordinator.attach()) { stopSelfResult(id); continue }
                updateFinishing(coordinator.dispatch(token))
                if (observer == null && coordinator.attached) {
                    observer = serviceScope.launch {
                        runtime.controller.state.collect { updateFinishing(coordinator.refresh()) }
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        // Sin I/O ni carga de sonidos antes de cumplir el plazo de startForeground().
        if (!coordinator.attach()) { stopSelfResult(startId); return START_NOT_STICKY }
        val token = intent?.takeIf { it.action == ACTION_COMMAND }?.data
            ?.takeIf { it.scheme == "boxingtimer" && it.host == "session" }?.lastPathSegment
        if (intent?.action == ACTION_REFRESH) lastNotification?.let { notifications.show(it) }
        commands.trySend(startId to token)
        return START_NOT_STICKY // Nunca reconstruir automáticamente una sesión en ejecución.
    }

    @Synchronized private fun updateFinishing(guard: SessionGuard?) {
        if (guard == finishGuard) return
        finishing?.cancel()
        finishGuard = guard
        val graceMillis = completionAudioGraceMillis(runtime.controller.state.value, runtime.soundCatalog)
        if (guard != null) finishing = serviceScope.launch {
            delay(graceMillis) // Una sola cola acotada de audio; no genera eventos del motor.
            coordinator.finish(guard)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        runtime.reportService("Android interrumpió el servicio. La sesión no se reanudará automáticamente.")
        runtime.detachService(owner)
        synchronized(lease) { lease.update(false, SystemClock.elapsedRealtime()) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        runtime.detachService(owner) // Impide audio nuevo inmediatamente, antes de persistir en coroutine.
        synchronized(lease) { lease.update(false, SystemClock.elapsedRealtime()) }
        serviceScope.cancel()
        commands.close()
        if (receiverRegistered) unregisterReceiver(clockChanged)
        // El scope de aplicación permite completar una pausa sin bloquear el hilo principal.
        runtime.scope.launch {
            // No actuar sobre un servicio nuevo que haya adquirido el mismo controlador.
            coordinator.destroyed { !runtime.serviceAttached }
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_COMMAND = "org.example.intervalos.local.TRAINING_COMMAND"
        const val ACTION_REFRESH = "org.example.intervalos.local.REFRESH_NOTIFICATION"
    }
}
