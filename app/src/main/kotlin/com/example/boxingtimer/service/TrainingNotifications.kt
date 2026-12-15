package com.example.boxingtimer.service

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.core.net.toUri
import android.graphics.drawable.Icon
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.InflateException
import android.view.View
import android.widget.RemoteViews
import com.example.boxingtimer.ExperimentalActivity
import com.example.boxingtimer.R
import com.example.boxingtimer.session.*
import com.example.boxingtimer.engine.Phase

internal class TrainingNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val publisher = NotificationFallbackPublisher(
        recoverable = { it is Resources.NotFoundException || it is InflateException ||
            it is RemoteViews.ActionException || it is IllegalArgumentException },
        diagnostic = { Log.w("TrainingNotification", "Diseño personalizado no disponible; se conserva la notificación estándar.", it) },
    )
    fun channel() {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Entrenamiento", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Estado y controles del temporizador. Los avisos los reproduce el entrenamiento."
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }
    fun permitted(): Boolean = notificationVisible(Build.VERSION.SDK_INT,
        Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        manager.areNotificationsEnabled(), manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)

    private fun base(): Notification.Builder = Notification.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_training)
        .setCategory(Notification.CATEGORY_PROGRESS)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, ExperimentalActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

    fun bootstrap(): Notification = base().setContentTitle("Temporizador de boxeo")
        .setContentText("Preparando el entrenamiento…").setShowWhen(false).build()

    fun build(model: TrainingNotification, custom: Boolean = true): Notification {
        val builder = base().setContentTitle(model.title).setContentText(model.detail)
        val deadline = model.deadlineElapsedMillis
        if (deadline != null && !custom) {
            // Android convierte el when civil al reloj de su Chronometer. El motor no usa este valor.
            builder.setWhen(System.currentTimeMillis() + deadline - SystemClock.elapsedRealtime())
                .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        } else builder.setShowWhen(false).setUsesChronometer(false)
        model.toggle?.let {
            val paused = it.command == SessionCommand.Resume
            builder.addAction(Notification.Action.Builder(
                Icon.createWithResource(context, if (paused) R.drawable.ic_resume else R.drawable.ic_pause),
                if (paused) "Reanudar" else "Pausar", actionIntent(it),
            ).build())
        }
        model.stop?.let {
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_stop), "Detener", actionIntent(it)).build())
        }
        if (custom) builder.setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(content(model, R.layout.notification_training_compact, false))
            .setCustomBigContentView(content(model, R.layout.notification_training_expanded, true))
        return builder.build()
    }

    private fun content(model: TrainingNotification, layout: Int, expanded: Boolean): RemoteViews {
        val visual = model.visual
        val accent = context.getColor(when (visual.phase) {
            Phase.PREPARATION -> R.color.notification_preparation
            Phase.ROUND -> R.color.notification_round
            Phase.REST -> R.color.notification_rest
            null -> R.color.notification_text
        })
        return RemoteViews(context.packageName, layout).apply {
            setTextViewText(R.id.notification_phase, visual.phaseLabel)
            setTextColor(R.id.notification_phase, accent)
            val deadline = model.deadlineElapsedMillis
            setViewVisibility(R.id.notification_clock, if (deadline != null) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.notification_frozen, if (deadline == null) View.VISIBLE else View.GONE)
            setTextViewText(R.id.notification_frozen, visual.frozenTime)
            setContentDescription(R.id.notification_frozen, "Tiempo restante: ${visual.frozenTime}")
            setChronometerCountDown(R.id.notification_clock, true)
            // Base monotónica exacta del controlador, sin añadir segundos ni otro reloj.
            // En pausa se usa texto: una reinflación del sistema no recalcula el tiempo guardado.
            setChronometer(R.id.notification_clock, deadline ?: 0L, null, deadline != null)
            if (expanded) {
                setTextViewText(R.id.notification_round_label, visual.roundLabel)
                setTextViewText(R.id.notification_routine, visual.routineName)
                setContentDescription(R.id.notification_routine, visual.routineName)
                setProgressBar(R.id.notification_progress, 100, visual.progressPercent, false)
                setContentDescription(R.id.notification_progress, "Progreso de fase: ${visual.progressPercent} %")
            }
        }
    }

    private fun actionIntent(action: NotificationAction): PendingIntent {
        val intent = Intent(context, TrainingActionReceiver::class.java)
            .setAction(TrainingService.ACTION_COMMAND)
            .setData("boxingtimer://session/${action.token}".toUri())
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }
    fun show(model: TrainingNotification) {
        // La promoción del FGS siempre publica una notificación, aunque Android la oculte por permiso.
        try {
            if (permitted()) publisher.publish(
                custom = { manager.notify(ID, build(model)) },
                standard = { manager.notify(ID, build(model, custom = false)) },
            )
        } catch (_: SecurityException) {
            // El permiso puede ser revocado entre la consulta y notify(). No afecta al motor.
        }
    }
    companion object {
        const val ID = 1001
        const val CHANNEL = "training_silent_v1"
    }
}
