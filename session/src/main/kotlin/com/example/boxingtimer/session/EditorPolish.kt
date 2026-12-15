package com.example.boxingtimer.session

/** Mensajes de presentación; la validación y normalización del modelo no cambian. */
fun RoutineForm.visibleNameError(interacted: Boolean): String? {
    if (!interacted || errors()["name"] == null) return null
    val normalized = name.trim()
    return when {
        normalized.isEmpty() -> "Escribe un nombre para la rutina"
        normalized.length > 60 -> "El nombre no puede superar 60 caracteres"
        else -> "El nombre no puede contener caracteres de control"
    }
}

/** Copia provisional: no persiste ni modifica otros campos. */
fun RoutineForm.withDurationInput(phase: String, minutes: String, seconds: String): RoutineForm {
    require(phase in listOf("preparation", "round", "rest"))
    return copy(times = times + (phase + "Min" to minutes) + (phase + "Sec" to seconds))
}

fun audioMasterStatusText(enabled: Boolean) = if (enabled) "Los sonidos están activados"
    else "Modo silencioso: el entrenamiento continúa sin sonidos"

fun alertsExpansionDescription(expanded: Boolean) = if (expanded) "Contraer avisos" else "Expandir avisos"
