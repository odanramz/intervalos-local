package com.example.boxingtimer.session

import com.example.boxingtimer.engine.Phase

/** Solo color: la advertencia procede de la proyección existente, incluido su umbral. */
fun TrainingPresentation.accentArgb(): Long = when {
    warning -> 0xFFFF9800
    phaseKind == Phase.PREPARATION -> 0xFFFFD600
    phaseKind == Phase.ROUND -> 0xFF00E676
    phaseKind == Phase.REST -> 0xFFFF5252
    else -> 0xFFFFFFFF
}
