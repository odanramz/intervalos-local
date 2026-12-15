package com.example.boxingtimer.session

import com.example.boxingtimer.engine.SessionStatus

enum class RoutineNoticeKind { CATALOG, APPLIED }

/** Filtra por destino, sin borrar el aviso compartido ni comparar textos traducidos. */
fun RoutinesUiState.catalogNotice(): String? = notice?.takeIf { noticeKind == RoutineNoticeKind.CATALOG }

fun RoutinesUiState.trainingNotice(session:SessionState):String? = notice?.takeIf {
    noticeKind == RoutineNoticeKind.APPLIED && session.initialized &&
        session.training?.status !in listOf(SessionStatus.RUNNING,SessionStatus.PAUSED,SessionStatus.COMPLETED) &&
        appliedNoticeRoutine == session.routine
}

/** Medidas del contenido en dp, calculadas por Compose con la fuente efectiva. */
fun useWideTraining(width:Float,height:Float,controlsWidth:Float,controlsHeight:Float,panelMinWidth:Float):Boolean {
    val usable=width-12f
    return usable>0 && usable*0.38f>=controlsWidth && usable*0.62f>=panelMinWidth &&
        height < controlsHeight+232f+8f
}

fun adaptiveIndicatorLabel(full:String,short:String,measuredWidth:Float,availableWidth:Float):String =
    if(measuredWidth<=availableWidth) full else short
