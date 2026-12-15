package com.example.boxingtimer.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Acción explícita e inmutable de notificación. Permite capturar un inicio rechazado por Android. */
class TrainingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TrainingService.ACTION_COMMAND) return
        val data = intent.data ?: return
        if (data.scheme != "boxingtimer" || data.host != "session") return
        val token = data.lastPathSegment ?: return
        TrainingServiceLauncher.request(context, token)
    }
}
