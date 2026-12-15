package com.example.boxingtimer.ui.routines

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.KeyboardType
import com.example.boxingtimer.session.*

@Composable
fun RoutinesScreen(ui:RoutinesUiState,session:SessionState,vm:RoutinesViewModel) {
    val p=vm.presenter
    val form=ui.form
    val error=ui.error
    val notice=ui.catalogNotice()
    val deleting=ui.delete
    BackHandler(form!=null) { p.cancel() }
    LazyColumn(Modifier.fillMaxSize().imePadding().padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        item { Text(if(form==null) "Mis rutinas" else if(form.id==null) "Nueva rutina" else "Editar rutina",style=MaterialTheme.typography.headlineMedium) }
        if(error!=null) item { Text(error,color=MaterialTheme.colorScheme.error); if(form==null) TextButton(onClick=p::reload,enabled=!ui.busy) { Text("Volver a cargar") } }
        if(notice!=null) item { Text(notice) }
        if(form!=null) {
            item { RoutineEditor(form,ui.busy,p::change) }
            item { Button(onClick=vm::save,enabled=!ui.busy && form.errors().isEmpty(),modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) { Text("Guardar rutina") }
                OutlinedButton(onClick=p::cancel,enabled=!ui.busy,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) { Text("Cancelar") } }
        } else {
            item { Button(onClick=p::create,enabled=!ui.busy && !ui.loading,modifier=Modifier.fillMaxWidth().heightIn(min=56.dp)) { Text("Crear rutina") } }
            if(ui.loading) item { Text("Cargando rutinas…") }
            else if(ui.routines.isEmpty() && error==null) item { Text("Aún no tienes rutinas. Crea la primera para guardar tu entrenamiento.") }
            if(!session.trainingPresentation().canConfigure) item { Text("Hay una sesión activa o pausada. Puedes editar el catálogo; para usar otra rutina, primero detén el entrenamiento.") }
            items(ui.routines,key={it.reference.id}) { r ->
                RoutineCard(r,session,ui.busy,onUse={vm.use(r)},onEdit={p.edit(r)},
                    onDuplicate={vm.duplicate(r)},onDelete={p.askDelete(r)})
            }
        }
        if(ui.busy) item { Text("Guardando cambios…") }
    }
    if(deleting!=null) AlertDialog(onDismissRequest={if(!ui.busy)p.askDelete(null)},title={Text("Eliminar rutina")},
        text={Text((error?.let { "$it\n\n" } ?: "") + "¿Eliminar «${deleting.reference.name}»? La configuración de un entrenamiento ya aplicado se conservará como copia.")},
        confirmButton={TextButton(onClick=vm::delete,enabled=!ui.busy){Text("Eliminar")}},
        dismissButton={TextButton(onClick={p.askDelete(null)},enabled=!ui.busy){Text("Cancelar")}})
    if(ui.discard) AlertDialog(onDismissRequest={p.discard(false)},title={Text("Salir del editor")},
        text={Text("Los cambios sin guardar se perderán.")},confirmButton={TextButton(onClick={p.discard(true)}){Text("Descartar")}},
        dismissButton={TextButton(onClick={p.discard(false)}){Text("Continuar editando")}})
}

@Composable
fun RoutineEditor(f:RoutineForm,busy:Boolean,change:(RoutineForm)->Unit) {
    val errors=f.errors()
    var nameInteracted by rememberSaveable(f.id) { mutableStateOf(false) }
    var nameFocused by remember { mutableStateOf(false) }
    var expanded by rememberSaveable(f.id) { mutableStateOf(false) }
    var unifying by rememberSaveable(f.id) { mutableStateOf(false) }
    var warningChoice by rememberSaveable(f.id) { mutableStateOf<Boolean?>(null) }
    var countdownChoice by rememberSaveable(f.id) { mutableStateOf<Boolean?>(null) }
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        FormField("Nombre de la rutina",f.name,f.visibleNameError(nameInteracted),!busy,numeric = false,example = "Ej.: Boxeo rápido",
            helper="Máximo 60 caracteres", modifier = Modifier.onFocusChanged {
                if(nameFocused && !it.isFocused) nameInteracted=true
                nameFocused=it.isFocused
            }) { nameInteracted=true; change(f.copy(name=it)) }
        BoxWithConstraints {
            val stacked = !routineEditorTwoColumns(maxWidth.value,LocalDensity.current.fontScale)
            if (stacked) {
                Column { RoundsField(f,busy,change); Toggle("Ilimitados",f.infinite,!busy) { change(f.copy(infinite=it)) } }
            } else Row(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { RoundsField(f,busy,change) }
                Column(Modifier.weight(1f)) { Toggle("Ilimitados",f.infinite,!busy) { change(f.copy(infinite=it)) } }
            }
        }
        BoxWithConstraints {
            if(!routineEditorTwoColumns(maxWidth.value,LocalDensity.current.fontScale)) {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    DurationField("Tiempo de round","round",f,busy,change)
                    DurationField("Tiempo de descanso","rest",f,busy,change)
                }
            } else Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { DurationField("Tiempo de round","round",f,busy,change) }
                Column(Modifier.weight(1f)) { DurationField("Tiempo de descanso","rest",f,busy,change) }
            }
        }
        DurationField("Tiempo de preparación","preparation",f,busy,change)
        OutlinedButton(onClick={expanded=!expanded},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) { Text("Avisos del entrenamiento")
                    Text(if(f.unified) "Se aplican a todas las fases" else "Configuración anterior personalizada",style=MaterialTheme.typography.bodySmall) }
                Text(if(expanded) "▴" else "▾",style=MaterialTheme.typography.titleLarge,
                    modifier=Modifier.semantics { contentDescription=alertsExpansionDescription(expanded) })
            }
        }
        if(!f.unified) {
            Text("Configuración anterior personalizada. Se conservarán sus ajustes actuales al guardar.")
            TextButton(onClick={warningChoice=null;countdownChoice=null;unifying=true},enabled=!busy) { Text("Unificar avisos") }
        }
        if(expanded) {
            if(f.unified) {
                Toggle("Aviso a 10 segundos",f.alerts.getValue("round").warningEnabled,!busy) {
                    change(f.unify(it,f.alerts.getValue("round").countdownEnabled)) }
                Toggle("Cuenta regresiva 3, 2, 1",f.alerts.getValue("round").countdownEnabled,!busy) {
                    change(f.unify(f.alerts.getValue("round").warningEnabled,it)) }
            } else {
                for((key,label) in listOf("preparation" to "Preparación","round" to "Round","rest" to "Descanso")) {
                    val a=f.alerts.getValue(key)
                    Text("$label: aviso ${if(a.warningEnabled) "sí" else "no"} (${f.warnings[key]} s), cuenta regresiva ${if(a.countdownEnabled) "sí" else "no"}, entrada ${if(a.transitionEnabled) "sí" else "no"}.")
                }
                Text("Finalización: ${if(f.finish) "activada" else "desactivada"}.")
            }
        }
        errors.filterKeys { it.endsWith("Warning") }.values.distinct().forEach { Text(it,color=MaterialTheme.colorScheme.error) }
        Text("Las fases de 0 segundos se omiten. Los avisos que no caben no se reproducen.",style=MaterialTheme.typography.bodySmall)
    }
    if(unifying) AlertDialog(onDismissRequest={unifying=false}, title={Text("Unificar avisos")},
        text={ Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Elige ambos valores. Los cambios afectarán solo al borrador hasta Guardar rutina.")
            ExplicitChoice("Aviso a 10 segundos",warningChoice) { warningChoice=it }
            ExplicitChoice("Cuenta regresiva 3, 2, 1",countdownChoice) { countdownChoice=it }
            if(warningChoice!=null && countdownChoice!=null) f.alertComparison(warningChoice!!,countdownChoice!!).forEach { Text(it) }
        } },
        confirmButton={TextButton(enabled=!busy && warningChoice!=null && countdownChoice!=null,onClick={
            change(f.unify(warningChoice!!,countdownChoice!!)); unifying=false; expanded=true }) { Text("Aplicar al borrador") }},
        dismissButton={TextButton(onClick={unifying=false}) { Text("Cancelar") }})
}

@Composable private fun RoundsField(f:RoutineForm,busy:Boolean,change:(RoutineForm)->Unit) {
    if(f.infinite) Text("Número de rounds: ilimitados",Modifier.heightIn(min=48.dp))
    else FormField("Número de rounds",f.rounds,f.errors()["rounds"],!busy) { change(f.copy(rounds=it)) }
}
@Composable private fun ExplicitChoice(label:String,value:Boolean?,choose:(Boolean)->Unit) {
    Text(label)
    Column { TextButton(onClick={choose(true)},modifier=Modifier.heightIn(min=48.dp)) { Text("${if(value==true) "✓ " else ""}Activado") }
        TextButton(onClick={choose(false)},modifier=Modifier.heightIn(min=48.dp)) { Text("${if(value==false) "✓ " else ""}Desactivado") } }
}
@Composable private fun DurationField(label:String,phase:String,f:RoutineForm,busy:Boolean,change:(RoutineForm)->Unit) {
    var editing by rememberSaveable(f.id,phase) { mutableStateOf(false) }
    var minutes by rememberSaveable(f.id,phase) { mutableStateOf("") }
    var seconds by rememberSaveable(f.id,phase) { mutableStateOf("") }
    Column {
        Text(label,style=MaterialTheme.typography.labelLarge)
        OutlinedButton(onClick={minutes=f.times.getValue(phase+"Min");seconds=f.times.getValue(phase+"Sec");editing=true},
            enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp).semantics { contentDescription="$label, editar minutos y segundos" }) {
            Text(f.times.getValue(phase+"Min").padStart(2,'0')+":"+f.times.getValue(phase+"Sec").padStart(2,'0'),style=MaterialTheme.typography.titleLarge)
        }
        listOf(phase+"Min",phase+"Sec").mapNotNull { f.errors()[it] }.distinct().forEach { Text(it,color=MaterialTheme.colorScheme.error) }
    }
    if(editing) {
        val proposed=f.withDurationInput(phase,minutes,seconds)
        val errors=proposed.errors()
        Dialog(onDismissRequest={}) {
            Surface(shape=MaterialTheme.shapes.extraLarge,color=MaterialTheme.colorScheme.surface,
                tonalElevation=6.dp) {
                Column(Modifier.fillMaxWidth().padding(20.dp)) {
                    Text(label,style=MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.weight(1f,fill=false).verticalScroll(androidx.compose.foundation.rememberScrollState()),
                        verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        DurationNumberField("Minutos",minutes,errors[phase+"Min"],!busy) { minutes=it }
                        DurationNumberField("Segundos",seconds,errors[phase+"Sec"],!busy) { seconds=it }
                    }
                    Spacer(Modifier.height(12.dp))
                    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,
                        verticalArrangement=Arrangement.spacedBy(4.dp)) {
                        TextButton(modifier=Modifier.heightIn(min=48.dp),onClick={editing=false}) { Text("Cancelar") }
                        FilledTonalButton(modifier=Modifier.heightIn(min=48.dp),
                            enabled=!busy && errors[phase+"Min"]==null && errors[phase+"Sec"]==null,
                            onClick={change(proposed);editing=false}) { Text("Aplicar") }
                    }
                }
            }
        }
    }
}
@Composable
private fun FormField(label:String,value:String,error:String?,enabled:Boolean,modifier: Modifier = Modifier,numeric:Boolean=true,example:String?=null,helper:String?=null,onChange:(String)->Unit) {
    OutlinedTextField(value,onChange,enabled=enabled,label={Text(label)},placeholder=example?.let { { Text(it) } },isError=error!=null,
        supportingText=(error ?: helper)?.let { message -> { Text(message) } },singleLine=true,
        keyboardOptions=KeyboardOptions(keyboardType=if(numeric) KeyboardType.Number else KeyboardType.Text),modifier=modifier.fillMaxWidth())
}
@Composable
private fun Toggle(label:String,value:Boolean,enabled:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp),horizontalArrangement=Arrangement.SpaceBetween,
        verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f)); Switch(value,onChange,enabled=enabled,colors=SwitchDefaults.colors(checkedTrackColor=Color(0xFF3DAF66)),
            modifier=Modifier.semantics { contentDescription = label })
    }
}



/** Selecciona al recibir foco, sin solicitar foco ni abrir el teclado al abrir el diálogo. */
@Composable private fun DurationNumberField(label:String,value:String,error:String?,enabled:Boolean,onChange:(String)->Unit) {
    var input by rememberSaveable(stateSaver=TextFieldValue.Saver) { mutableStateOf(TextFieldValue(value)) }
    var focused by remember { mutableStateOf(false) }
    var selectOnFocus by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if(input.text!=value) input=TextFieldValue(value) }
    LaunchedEffect(selectOnFocus) {
        if(selectOnFocus) { input=input.copy(selection=TextRange(0,input.text.length));selectOnFocus=false }
    }
    OutlinedTextField(input,{ next -> input=next; if(next.text!=value) onChange(next.text) },
        enabled=enabled,label={Text(label)},isError=error!=null,
        supportingText=error?.let { message -> { Text(message) } },singleLine=true,
        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),
        modifier=Modifier.fillMaxWidth().onFocusChanged {
            if(it.isFocused && !focused) selectOnFocus=true
            focused=it.isFocused
        })
}
