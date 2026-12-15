package com.example.boxingtimer.ui.training

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.boxingtimer.engine.Phase
import com.example.boxingtimer.session.*

private val Background = Color.Black
private val Surface = Color(0xFF1C2024)
private val Green = Color(0xFF62D995)
private val Orange = Color(0xFFFFAD55)

@Composable
fun TrainingScreen(state: SessionState, busy: Boolean, message: String?,
                   onCommand: (SessionCommand) -> Unit,
                   notificationsAllowed: Boolean, onNotifications: () -> Unit, appliedCopy: Boolean = false, serviceAttached: Boolean = false) {
    val model = state.trainingPresentation(busy,serviceAttached)
    val visibleMessage = state.trainingMessage(message)
    val phaseColor = Color(model.accentArgb())
    MaterialTheme(colorScheme = darkColorScheme(primary = Green, onPrimary = Background,
        background = Background, surface = Surface, onSurface = Color(0xFFF5F7FA))) {
        Surface(Modifier.fillMaxSize(), color = Background) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density=LocalDensity.current
                val measurer=rememberTextMeasurer()
                val buttonStyle=MaterialTheme.typography.titleLarge
                val textWidth=listOf("Iniciar","Detener","Pausar","Reanudar").maxOf {
                    measurer.measure(it,style=buttonStyle,softWrap=false).size.width
                }
                val textHeight=measurer.measure("Reanudar",style=buttonStyle).size.height
                val controlsWidth=with(density){textWidth.toDp().value}+48f
                val controlsHeight=2*maxOf(64f,with(density){textHeight.toDp().value}+16f)+12f
                val wide=useWideTraining(maxWidth.value-32f,maxHeight.value-48f,controlsWidth,controlsHeight,240f)
                if(wide) {
                    Column(Modifier.fillMaxSize().padding(horizontal=16.dp,vertical=8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text((state.routine?.name ?: "Entrenamiento") + if(appliedCopy) " (copia)" else "",
                            style=MaterialTheme.typography.labelLarge,color=Green)
                        Row(Modifier.weight(1f).fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            WideTrainingPanel(state,phaseColor,Modifier.weight(0.62f).fillMaxHeight())
                            Column(Modifier.weight(0.38f).fillMaxHeight(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                SessionControls(model,busy,onCommand,Modifier.fillMaxWidth())
                                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                    val info=visibleMessage
                                    if(info!=null) Text(info.text,style=MaterialTheme.typography.bodySmall,color=if(info.attention) Orange else MaterialTheme.colorScheme.onSurface)
                                    if(!notificationsAllowed) OutlinedButton(onClick=onNotifications,modifier=Modifier.heightIn(min=48.dp)) { Text("Permitir notificaciones") }
                                }
                            }
                        }
                    }
                } else {
            // El Scaffold padre ya aplica barras del sistema y navegación inferior.
            Column(Modifier.fillMaxSize().padding(horizontal=16.dp, vertical=8.dp),
                verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text((state.routine?.name ?: "Entrenamiento") + if(appliedCopy) " (copia)" else "",
                    style=MaterialTheme.typography.labelLarge, color=Green)
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val panel = state.trainingPanel()
                    if (panel.summary) {
                        Text(model.status, style = MaterialTheme.typography.titleMedium)
                        TrainingSummary(panel)
                    } else {
                        Spacer(Modifier.height(16.dp))
                        TrainingPhasePanel(model, panel, phaseColor, modifier = Modifier.fillMaxWidth())
                    }
                    if (!notificationsAllowed) {
                        Text("Las notificaciones permiten consultar y controlar el entrenamiento fuera de la aplicación.", style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(onClick = onNotifications, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Permitir notificaciones") }
                    }
                    val info = visibleMessage
                    if (info != null) Text(info.text, color = if (info.attention) Orange else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium)
                }
                SessionControls(model, busy, onCommand, Modifier.fillMaxWidth())
            }
                }
            }
        }
    }
}

@Composable
fun SessionControls(model: TrainingPresentation, busy: Boolean, onCommand: (SessionCommand) -> Unit,
                    modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { onCommand(model.primary) }, enabled = model.primaryEnabled,
            colors = ButtonDefaults.buttonColors(containerColor = if(model.primary == SessionCommand.Stop) Color(0xFFFF7777) else Green, contentColor = Background),
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
            Text(model.primaryLabel, style = MaterialTheme.typography.titleLarge)
        }
        if (!model.completed) OutlinedButton(onClick = { onCommand(model.secondary) }, enabled = model.secondaryEnabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
            Text(model.secondaryLabel, style = MaterialTheme.typography.titleLarge)
        }
        if (busy) Text("Procesando orden…", style = MaterialTheme.typography.labelMedium)
    }
}
