package com.example.boxingtimer.service

import android.app.Activity
import android.content.Intent
import android.content.Context
import androidx.core.net.toUri
import com.example.boxingtimer.BoxingTimerApplication
import com.example.boxingtimer.session.SessionCommand

/** Solo se invoca como consecuencia de una acción visible del usuario. No programa reintentos. */
object TrainingServiceLauncher {
    suspend fun send(activity: Activity, command: SessionCommand): Boolean {
        val runtime = (activity.application as BoxingTimerApplication).sessions
        val state = runtime.controller.initialize()
        if (!state.initialized || activity.isFinishing || activity.isDestroyed) return false
        val action = runtime.notificationActions.issue(command, state)
        return request(activity, action.token)
    }

    internal fun request(context: Context, token: String): Boolean {
        val runtime = (context.applicationContext as BoxingTimerApplication).sessions
        val intent = Intent(context, TrainingService::class.java)
            .setAction(TrainingService.ACTION_COMMAND)
            .setData("boxingtimer://session/$token".toUri())
        return try {
            context.startForegroundService(intent)
            true
        } catch (e: RuntimeException) {
            // Incluye SecurityException y ForegroundServiceStartNotAllowedException (API 31+).
            runtime.reportService("Android no permitió iniciar el servicio. Vuelve a la aplicación e inténtalo de nuevo. ${e.message.orEmpty()}")
            false
        }
    }
}
