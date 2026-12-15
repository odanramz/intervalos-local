package com.example.boxingtimer.ui.training

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.boxingtimer.SessionRuntime
import com.example.boxingtimer.engine.TrainingConfig
import com.example.boxingtimer.engine.SessionStatus
import com.example.boxingtimer.session.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

class TrainingViewModel(private val runtime: SessionRuntime) : ViewModel() {
    val session = runtime.controller.state
    val serviceMessage = runtime.serviceMessage
    val serviceAttachment = runtime.serviceAttachment
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val gate = Mutex()

    fun control(command: SessionCommand, send: suspend (SessionCommand) -> Boolean) {
        if (!gate.tryLock()) return
        mutableBusy.value = true
        viewModelScope.launch {
            try {
                if(command is SessionCommand.AcknowledgeCompletion) {
                    val result=runtime.controller.execute(command)
                    if(!result.accepted) runtime.reportService("No se confirmó el regreso al resumen. Revisa el estado e inténtalo de nuevo.")
                    return@launch
                }
                val before = session.value.revision
                if (send(command)) {
                    val confirmed = withTimeoutOrNull(15_000) {
                        session.first { state ->
                            state.revision > before && (state.error != null || when (command) {
                                SessionCommand.Start, SessionCommand.Resume -> state.training?.status == SessionStatus.RUNNING
                                SessionCommand.Pause -> state.training?.status in listOf(SessionStatus.PAUSED, SessionStatus.COMPLETED)
                                SessionCommand.Stop -> state.training?.status == SessionStatus.STOPPED
                                else -> true
                            })
                        }
                    }
                    if (confirmed == null) runtime.reportService("No se confirmó la orden. Revisa el estado antes de volver a pulsar.")
                }
            } finally { mutableBusy.value = false; gate.unlock() }
        }
    }

    fun useTestRoutine() {
        if (!gate.tryLock()) return
        mutableBusy.value = true
        viewModelScope.launch {
            try {
                if (session.value.trainingPresentation().canConfigure) {
                    val result = runtime.controller.execute(SessionCommand.Configure(TrainingConfig(15, 45, 15, 2)))
                    if (result.accepted) runtime.reportService("Prueba de 2 minutos seleccionada: preparación 15 s, 2 rounds de 45 s y descanso 15 s.")
                }
            } finally { mutableBusy.value = false; gate.unlock() }
        }
    }
}
