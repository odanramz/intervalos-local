package com.example.boxingtimer.ui.routines

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.boxingtimer.session.*

// Mismos tonos de fase que Entrenamiento, sin modificar su implementación.
private val CardGraphite = Color(0xFF252A30)
private val MetricGraphite = Color(0xFF1C2024)
private val CardText = Color(0xFFF5F7FA)
private val RoundGreen = Color(0xFF62D995)
private val PreparationYellow = Color(0xFFF6D365)
private val RestRed = Color(0xFFFF7777)

@Composable
internal fun RoutineCard(routine: Routine, session: SessionState, busy: Boolean,
                         onUse: () -> Unit, onEdit: () -> Unit,
                         onDuplicate: () -> Unit, onDelete: () -> Unit) {
    val model = routine.cardPresentation(session, busy)
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CardGraphite, contentColor = CardText)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(model.name, Modifier.weight(1f).padding(top = 8.dp, end = 4.dp),
                    style = MaterialTheme.typography.titleLarge)
                RoutineOptions(routine, !busy, onEdit, onDuplicate, onDelete)
            }
            RoutineMetrics(model)
            if (model.previousRevisionApplied) Text("Aplicada una versión anterior",
                style = MaterialTheme.typography.bodySmall)
            RoutineFooter(model, onUse)
        }
    }
}

@Composable
private fun RoutineMetrics(model: RoutineCardPresentation) {
    val entries = listOf(
        Triple("PREP.", model.preparation, PreparationYellow),
        Triple("ROUND", model.round, RoundGreen),
        Triple("DESC.", model.rest, RestRed),
    )
    val fullLabels = listOf("Preparación", "Round", "Descanso")
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val labelStyle = MaterialTheme.typography.labelMedium
    val timeStyle = MaterialTheme.typography.titleMedium
    val widest = entries.maxOf { (label, time, _) ->
        maxOf(measurer.measure(label, labelStyle, softWrap = false).size.width,
            measurer.measure(time, timeStyle, softWrap = false).size.width)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val horizontal = routineMetricsFitRow(maxWidth.value, with(density) { widest.toDp().value })
        @Composable fun metric(index: Int, modifier: Modifier) {
            val (label, time, color) = entries[index]
            Surface(modifier.clearAndSetSemantics { contentDescription = "${fullLabels[index]}: $time" },
                color = MetricGraphite, shape = RoundedCornerShape(10.dp)) {
                Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(label, style = labelStyle, color = color, textAlign = TextAlign.Center)
                    Text(time, style = timeStyle, color = color, textAlign = TextAlign.Center)
                }
            }
        }
        if (horizontal) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            entries.indices.forEach { metric(it, Modifier.weight(1f)) }
        } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            entries.indices.forEach { metric(it, Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun RoutineFooter(model: RoutineCardPresentation, onUse: () -> Unit) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val summaryStyle = MaterialTheme.typography.bodyMedium
    val actionStyle = MaterialTheme.typography.labelLarge
    val summaryWidth = with(density) {
        measurer.measure(model.summary, summaryStyle, softWrap = false).size.width.toDp().value
    }
    val actionWidth = maxOf(64f, with(density) {
        measurer.measure("Usar", actionStyle, softWrap = false).size.width.toDp().value
    } + 32f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        @Composable fun summary() {
            if (summaryWidth <= maxWidth.value) Text(model.summary, style = summaryStyle)
            else Column {
                Text(model.rounds, style = summaryStyle)
                Text(model.total, style = summaryStyle)
            }
        }
        @Composable fun use() {
            Button(onClick = onUse, enabled = model.useEnabled,
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Usar ${model.name}" },
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RoundGreen, contentColor = Color(0xFF101214))) {
                Text("Usar", style = actionStyle)
            }
        }
        if (model.inUse) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            summary()
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clearAndSetSemantics { contentDescription = "${model.name}, en uso"; selected = true }) {
                Canvas(Modifier.size(20.dp).padding(2.dp)) {
                    drawLine(RoundGreen, Offset(size.width * .1f, size.height * .5f),
                        Offset(size.width * .4f, size.height * .8f), 2.dp.toPx(), StrokeCap.Round)
                    drawLine(RoundGreen, Offset(size.width * .4f, size.height * .8f),
                        Offset(size.width * .9f, size.height * .2f), 2.dp.toPx(), StrokeCap.Round)
                }
                Text("En uso", Modifier.padding(start = 4.dp), color = RoundGreen, style = summaryStyle)
            }
        } else if (routineFooterFitsRow(maxWidth.value, summaryWidth, actionWidth)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(model.summary, Modifier.weight(1f), style = summaryStyle)
                use()
            }
        } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            summary()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { use() }
        }
    }
}

@Composable
private fun RoutineOptions(routine: Routine, enabled: Boolean, onEdit: () -> Unit,
                           onDuplicate: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember(routine.reference.id, routine.reference.revision, enabled) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, enabled = enabled,
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Más opciones de ${routine.reference.name}" }) {
            // Vector propio; no necesita una biblioteca adicional de iconos ni un glifo de fuente.
            Canvas(Modifier.size(24.dp)) {
                val color = if (enabled) CardText else CardText.copy(alpha = .38f)
                listOf(.25f, .5f, .75f).forEach {
                    drawCircle(color, radius = 2.dp.toPx(), center = Offset(size.width / 2, size.height * it))
                }
            }
        }
        DropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            listOf("Editar" to onEdit, "Duplicar" to onDuplicate, "Eliminar" to onDelete).forEach { (label, action) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { expanded = false; action() },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label ${routine.reference.name}" })
            }
        }
    }
}
