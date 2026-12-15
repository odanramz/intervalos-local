package com.example.boxingtimer.session

/** Metadatos de presentación en memoria, nunca persistidos. Lo desconocido sigue visible. */
enum class SessionMessageKind { ATTENTION, FOCUS_INFORMATION }

data class TrainingMessage(val text: String, val attention: Boolean)

/** Compartida por las dos orientaciones. Filtra antes de escoger el mensaje prioritario. */
fun SessionState.trainingMessage(other: String?): TrainingMessage? {
    if (error != null && errorKind != SessionMessageKind.FOCUS_INFORMATION) return TrainingMessage(error, true)
    return other?.let { TrainingMessage(it, false) }
}
