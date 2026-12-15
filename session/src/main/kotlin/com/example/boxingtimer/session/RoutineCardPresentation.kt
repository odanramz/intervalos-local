package com.example.boxingtimer.session

/** Proyección de catálogo y sesión; no conserva selección ni escribe persistencia. */
data class RoutineCardPresentation(
    val name: String,
    val preparation: String,
    val round: String,
    val rest: String,
    val rounds: String,
    val total: String,
    val inUse: Boolean,
    val previousRevisionApplied: Boolean,
    val useEnabled: Boolean,
) {
    val showUse: Boolean get() = !inUse
    val summary: String get() = "$rounds · $total"
}

fun Routine.cardPresentation(session: SessionState, busy: Boolean = false): RoutineCardPresentation {
    // Una revisión editada no representa el snapshot aplicado hasta pulsar Usar.
    val sameId = session.routine?.id == reference.id
    val exactRevision = sameId && session.routine?.revision == reference.revision
    return RoutineCardPresentation(
        reference.name,
        routineClock(config.preparationSeconds.toLong()),
        routineClock(config.roundSeconds.toLong()),
        routineClock(config.restSeconds.toLong()),
        config.rounds?.let { if (it == 1) "1 round" else "$it rounds" } ?: "∞ rounds",
        config.totalMillis?.let { "Total ${routineClock(it / 1000)}" } ?: "Total indefinido",
        exactRevision, sameId && !exactRevision,
        !exactRevision && !busy && session.trainingPresentation().canConfigure,
    )
}

/** MM:SS / H:MM:SS, sin depender del idioma del dispositivo ni convertir a Int. */
internal fun routineClock(seconds: Long): String {
    require(seconds >= 0)
    val ss = (seconds % 60).toString().padStart(2, '0')
    val mm = ((seconds / 60) % 60).toString().padStart(2, '0')
    return if (seconds >= 3600) "${seconds / 3600}:$mm:$ss" else "$mm:$ss"
}

/** Los tamaños vienen de TextMeasurer con la densidad y fuente reales de Compose. */
fun routineMetricsFitRow(availableWidth: Float, widestText: Float): Boolean =
    availableWidth >= 3 * (widestText + 16f) + 16f

fun routineFooterFitsRow(availableWidth: Float, summaryWidth: Float, actionWidth: Float): Boolean =
    availableWidth >= summaryWidth + actionWidth + 12f
