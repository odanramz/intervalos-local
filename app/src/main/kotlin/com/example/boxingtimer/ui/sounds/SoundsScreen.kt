package com.example.boxingtimer.ui.sounds

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.boxingtimer.session.*
import com.example.boxingtimer.R

@Composable
fun SoundsScreen(model: SoundsViewModel, session: SessionState, serviceAttached: Boolean) {
    val master by model.master.collectAsStateWithLifecycle()
    val ui by model.presenter.state.collectAsStateWithLifecycle()
    val preview by model.preview.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, _ -> model.visible(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
        lifecycle.addObserver(observer)
        model.visible(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        onDispose { lifecycle.removeObserver(observer); model.visible(false) }
    }
    val canListen = master.loaded && master.enabled && session.canPreviewSounds(serviceAttached)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sonidos", style = MaterialTheme.typography.headlineMedium)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Sonidos de la aplicación", Modifier.weight(1f))
            Switch(master.enabled, model::setSoundsEnabled, enabled = master.loaded && !master.busy,
                colors = SwitchDefaults.colors(checkedTrackColor = androidx.compose.ui.graphics.Color(0xFF3DAF66)),
                modifier = Modifier.semantics { contentDescription = "Sonidos de la aplicación" })
        }
        Column(verticalArrangement=Arrangement.spacedBy(2.dp)) {
            Text(audioMasterStatusText(master.enabled))
            Text("Selecciones: sesiones nuevas. Interruptor: también la sesión actual.",
                style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        master.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!master.loaded && !master.busy) TextButton(onClick = model::retryMaster) { Text("Reintentar lectura del ajuste") }
        if (master.enabled && !session.canPreviewSounds(serviceAttached)) Text("La escucha previa estará disponible al detener o finalizar el entrenamiento.")
        ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (ui.loading) {
            if (ui.error == null) Text("Cargando sonidos…")
            else Button(onClick = model::reload) { Text("Reintentar lectura") }
        }
        ui.notice?.let { Text(it) }
        preview.message?.let { Text(it) }
        ui.categories(model.catalog).forEach { category ->
            Card(onClick = { model.presenter.open(category.use) },
                enabled = !ui.loading && !ui.busy, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(category.use.label, style = MaterialTheme.typography.titleMedium)
                        Text(if (ui.loading) "Cargando…" else category.saved.label,
                            style = MaterialTheme.typography.bodyLarge)
                        if (!ui.loading && !category.available) Text(
                            "No disponible aquí. Se usará: ${category.effective.label}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { model.presenter.open(category.use) },
                        enabled = !ui.loading && !ui.busy,
                        modifier = Modifier.heightIn(min = 48.dp).semantics {
                            contentDescription = "Cambiar ${category.use.label}; ver opciones"
                        }) { Text("Cambiar ›") }
                }
            }
        }
        OutlinedButton(onClick = model::defaults, enabled = ui.canRestoreDefaults(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Restaurar sonidos predeterminados") }
        Text("Advertencia: según cada fase. Cuenta regresiva: 3, 2, 1.", style = MaterialTheme.typography.bodySmall)
    }
    ui.editing?.let { use ->
        AlertDialog(
            onDismissRequest = model::closeSelector,
            title = { Text(use.label) },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Elige para guardar. La bocina solo reproduce.")
                    if (!canListen) Text("Vista previa no disponible: requiere sonidos activados y ninguna sesión activa o pausada.")
                    ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    ui.notice?.let { Text(it) }
                    preview.message?.let { Text(it) }
                    model.catalog.options(use).forEach { choice ->
                        val selected = ui.profile.choice(use) == choice
                        // Controles hermanos: la bocina no propaga pulsaciones a la selección.
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(onClick = { model.select(use, choice) },
                                enabled = !ui.loading && !ui.busy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                                    contentDescription = "${choice.label}, ${if (selected) "seleccionado" else "elegir y guardar"}"
                                }) { Text("${if (selected) "✓ " else ""}${choice.label}") }
                            PreviewButton(choice, canListen, preview, model)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = model::closeSelector, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cerrar")
                }
            }
        )
    }

}

@Composable
private fun PreviewButton(choice: SoundChoice, enabled: Boolean, preview: SoundPreviewState, model: SoundsViewModel) {
    val playing = preview.sound == choice
    IconButton(onClick = { if (playing) model.stopPreview() else model.listen(choice) }, enabled = enabled,
        modifier = Modifier.size(48.dp)) {
        Icon(painterResource(if (playing) R.drawable.ic_stop else R.drawable.ic_sound_preview),
            contentDescription = "${if (playing) "Detener vista previa de" else "Escuchar"} ${choice.label}",
            modifier = Modifier.size(24.dp))
    }
}
