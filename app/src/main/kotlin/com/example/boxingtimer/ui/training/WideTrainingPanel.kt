package com.example.boxingtimer.ui.training

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.example.boxingtimer.session.*

/** Sin mínimos verticales heredados: el reloj recibe el espacio restante real. */
@Composable
fun WideTrainingPanel(state:SessionState,color:Color,modifier:Modifier=Modifier) {
    val model=state.trainingPresentation()
    val panel=state.trainingPanel()
    if(panel.summary) {
        Column(modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(model.status,style=MaterialTheme.typography.labelLarge)
            val labels=listOf("ROUNDS","ROUND","DESCANSO","PREPARACIÓN","ADVERTENCIA","TOTAL")
            val values=listOf(panel.rounds,panel.roundTime,panel.restTime,panel.preparationTime,panel.warningTime,panel.totalTime)
            val colors=listOf(Color(0xFFFFFFFF),Color(0xFF00E676),Color(0xFFFF5252),Color(0xFFFFD600),Color(0xFFFF9800),Color(0xFFFFFFFF))
            repeat(2) { row ->
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    repeat(3) { col ->
                        val i=row*3+col
                        Surface(Modifier.weight(1f),shape=RoundedCornerShape(12.dp),color=Color.Black) {
                            Column(Modifier.padding(8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                FittingLabel(labels[i],when(i){3->"PREP.";4->"AVISO";else->labels[i]})
                                Text(values[i],style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum"),color=colors[i],
                                    modifier=Modifier.semantics { contentDescription=when(i) {
                                        0->panel.roundsDescription;4->"Advertencia del round: ${values[i]}";else->"${labels[i]}: ${values[i]}"
                                    } })
                            }
                        }
                    }
                }
            }
        }
    } else Box(modifier,contentAlignment=Alignment.Center) {
        TrainingPhasePanel(model,panel,Color(model.accentArgb()),Modifier.fillMaxSize().padding(top=8.dp))
    }
}

@Composable
private fun FittingLabel(full:String,short:String) {
    val measurer=rememberTextMeasurer();val style=MaterialTheme.typography.labelSmall
    BoxWithConstraints {
        val width=with(LocalDensity.current){maxWidth.toPx()}
        val label=adaptiveIndicatorLabel(full,short,measurer.measure(full,style=style,softWrap=false).size.width.toFloat(),width)
        Text(label,style=style,modifier=Modifier.semantics { contentDescription=full })
    }
}
