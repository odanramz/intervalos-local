package com.example.boxingtimer.ui.training

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.boxingtimer.session.*

private val PanelSurface=Color.Black
private val Neutral=Color(0xFFF5F7FA)
private val Preparation=Color(0xFFFFD600)
private val Round=Color(0xFF00E676)
private val Rest=Color(0xFFFF5252)
private val Warning=Color(0xFFFF9800)

@Composable
fun TrainingSummary(panel:TrainingPanelPresentation) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val digitWidth=(maxWidth.value-12f)/2f-32f
    val fontScale=LocalDensity.current.fontScale
    fun digits(value:String,preferred:Float)=minOf(preferred,digitWidth/(value.length*0.65f*fontScale))
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            MetricTile("ROUNDS",panel.rounds,Neutral,Modifier.weight(1f).fillMaxHeight(),
                panel.roundsDescription,valueSize=digits(panel.rounds,56f),neutral=true)
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                MetricTile("ROUND",panel.roundTime,Round,valueSize=digits(panel.roundTime,32f))
                MetricTile("DESCANSO",panel.restTime,Rest,valueSize=digits(panel.restTime,32f))
            }
        }
        SecondaryMetrics(panel)
    }
    }
}

@Composable
private fun MetricTile(label:String,value:String,color:Color,modifier:Modifier=Modifier,
                       description:String="$label $value",valueSize:Float=32f,neutral:Boolean=false) {
    Surface(modifier.fillMaxWidth(),shape=RoundedCornerShape(20.dp),color=Color.Black,
        border=BorderStroke(1.dp,color.copy(alpha=0.5f))) {
        Column(Modifier.padding(12.dp).heightIn(min=72.dp).semantics(mergeDescendants=true) {
            contentDescription=description
        },horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            Text(label,style=MaterialTheme.typography.labelLarge,color=color,textAlign=TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(value,fontSize=valueSize.sp,maxLines=1,
                fontWeight=FontWeight.Bold,color=color,textAlign=TextAlign.Center,
                style=MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings="tnum"))
        }
    }
}

/** Dos filas compartidas: alturas determinadas por el contenido más alto de cada fila. */
@Composable
private fun SecondaryMetrics(panel:TrainingPanelPresentation) {
    val labels=listOf("PREPARACIÓN","ADVERTENCIA","TOTAL")
    val values=listOf(panel.preparationTime,panel.warningTime,panel.totalTime)
    val colors=listOf(Preparation,Warning,Neutral)
    val measurer=rememberTextMeasurer()
    val labelStyle=MaterialTheme.typography.labelSmall
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available=with(LocalDensity.current) { ((maxWidth-16.dp)/3-16.dp).toPx() }
        val visibleLabels=labels.mapIndexed { i,label ->
            adaptiveIndicatorLabel(label,listOf("PREP.","AVISO","TOTAL")[i],
                measurer.measure(label,style=labelStyle,softWrap=false).size.width.toFloat(),available)
        }
        Row(Modifier.matchParentSize(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            repeat(3) { Surface(Modifier.weight(1f).fillMaxHeight(),shape=RoundedCornerShape(16.dp),color=PanelSurface) {} }
        }
        Column(Modifier.padding(vertical=10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                visibleLabels.forEachIndexed { i,label ->
                    Text(label,Modifier.weight(1f).padding(horizontal=8.dp).clearAndSetSemantics { contentDescription=labels[i] },
                        style=MaterialTheme.typography.labelSmall,textAlign=TextAlign.Center)
                }
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                values.forEachIndexed { i,value ->
                    Text(value,Modifier.weight(1f).padding(horizontal=8.dp).semantics {
                        contentDescription=if(i==1) "Advertencia del round: $value" else "${labels[i]}: $value"
                    },style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum"),
                        color=colors[i],textAlign=TextAlign.Center)
                }
            }
        }
    }
}

@Composable
fun TrainingPhasePanel(model:TrainingPresentation,panel:TrainingPanelPresentation,phaseColor:Color,
                       modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier, contentAlignment=Alignment.Center) {
        val diameter = if (constraints.hasBoundedHeight) minOf(maxWidth, maxHeight) else maxWidth
        Surface(Modifier.size(diameter),shape=androidx.compose.foundation.shape.CircleShape,
            color=Color.Black,border=BorderStroke(3.dp,phaseColor)) {
            BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                // El cuadrado inscrito mantiene todos los textos dentro de la circunferencia.
                val side=maxWidth*0.66f
                val density=LocalDensity.current
                val measurer=rememberTextMeasurer()
                val strings=listOf(panel.heading,
                    if(model.phaseKind!=null) { if(model.status=="Pausado") "PAUSADO" else model.status } else "",
                    model.time,panel.context,if(model.warning) "Últimos segundos" else "")
                val base=listOf(24f,16f,88f,16f,14f)
                val pixels=with(density){side.toPx()}
                val textStyle=MaterialTheme.typography.bodyLarge
                var factor=1f
                fun style(i:Int)=textStyle.copy(fontSize=(base[i]*factor).sp,
                    lineHeight=(base[i]*factor*1.15f).sp,
                    fontWeight=if(i==2) FontWeight.Bold else FontWeight.Normal,fontFeatureSettings="tnum")
                while(factor>0.1f) {
                    val sizes=strings.mapIndexed { i,t -> measurer.measure(t.ifEmpty { " " },style=style(i),softWrap=false).size }
                    if(sizes.maxOf{it.width}<=pixels && sizes.sumOf{it.height}+with(density){16.dp.toPx()}<=pixels) break
                    factor-=0.025f
                }
                Column(Modifier.size(side),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(4.dp,Alignment.CenterVertically)) {
                    strings.forEachIndexed { i,text ->
                        Text(text,style=style(i),maxLines=1,textAlign=TextAlign.Center,
                            color=if(i==0 || i==2 || i==4) phaseColor else Color.White,
                            modifier=if(i==2) Modifier.semantics { contentDescription="Tiempo restante: ${model.time}" } else Modifier)
                    }
                }
            }
        }
    }
}
