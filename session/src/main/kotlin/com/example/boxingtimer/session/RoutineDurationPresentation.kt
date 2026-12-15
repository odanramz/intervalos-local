package com.example.boxingtimer.session

import com.example.boxingtimer.engine.TrainingConfig

/** Duración fija de la configuración, independiente del reloj y de las pausas manuales. */
fun TrainingConfig.durationDescription(): String {
    val seconds = totalMillis?.div(1000) ?: return "Duración indefinida"
    val minutes = seconds / 60
    val time = if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, minutes % 60, seconds % 60)
        else "%d:%02d".format(minutes, seconds % 60)
    return "Duración total estimada: $time"
}
