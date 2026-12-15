package com.example.boxingtimer.session

import com.example.boxingtimer.engine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex

data class RoutineForm(
    val id: String? = null, val revision: Long = 0, val name: String = "",
    val times: Map<String,String> = mapOf("preparationMin" to "0","preparationSec" to "15","roundMin" to "3","roundSec" to "0","restMin" to "1","restSec" to "0"),
    val rounds: String = "3", val infinite: Boolean = false,
    val alerts: Map<String,PhaseAlerts> = listOf("preparation","round","rest").associateWith { PhaseAlerts() },
    val warnings: Map<String,String> = listOf("preparation","round","rest").associateWith { "10" },
    val finish: Boolean = true,
) {
    val unified: Boolean get() = finish && alerts.values.all { it.transitionEnabled } &&
        warnings.values.all { it.toIntOrNull() == 10 } &&
        alerts.values.map { it.warningEnabled }.distinct().size == 1 &&
        alerts.values.map { it.countdownEnabled }.distinct().size == 1
    fun unify(warning: Boolean, countdown: Boolean) = copy(
        alerts = alerts.mapValues { (_, a) -> a.copy(warningEnabled = warning, warningSeconds = 10,
            countdownEnabled = countdown, transitionEnabled = true) },
        warnings = warnings.mapValues { "10" }, finish = true)
    fun alertComparison(warning: Boolean, countdown: Boolean): List<String> =
        listOf("preparation" to "Preparación", "round" to "Round", "rest" to "Descanso").map { (key, label) ->
            val a = alerts.getValue(key)
            fun state(v: Boolean) = if (v) "activado" else "desactivado"
            "$label: aviso ${state(a.warningEnabled)} a ${warnings[key]} s → ${state(warning)} a 10 s; " +
                "cuenta regresiva ${state(a.countdownEnabled)} → ${state(countdown)}; entrada ${state(a.transitionEnabled)} → activada."
        } + "Finalización: ${if (finish) "activada" else "desactivada"} → activada."
    /** Normaliza solo formato numérico y espacios exteriores del nombre, no datos inválidos. */
    fun equivalentTo(other: RoutineForm): Boolean {
        fun normalized(form: RoutineForm): RoutineForm {
            fun number(value: String, range: LongRange) = value.toLongOrNull()?.takeIf { it in range }?.toString() ?: value
            return form.copy(name=form.name.trim(),
                times=form.times.mapValues { (key,value) -> number(value,if(key.endsWith("Min")) 0L..1440L else 0L..59L) },
                rounds=number(form.rounds,1L..9999L), warnings=form.warnings.mapValues { number(it.value,1L..86400L) })
        }
        return normalized(this) == normalized(other)
    }
    fun errors(): Map<String,String> {
        val e=mutableMapOf<String,String>()
        runCatching { validateRoutineName(name.trim()) }.exceptionOrNull()?.let { e["name"]=it.message!! }
        for (phase in listOf("preparation","round","rest")) {
            val min=times[phase+"Min"]?.toLongOrNull(); val sec=times[phase+"Sec"]?.toLongOrNull()
            if (min == null || min !in 0..1440) e[phase+"Min"]="Indica entre 0 y 1440 minutos"
            if (sec == null || sec !in 0..59) e[phase+"Sec"]="Indica entre 0 y 59 segundos"
            if (min != null && sec != null && min in 0..1440 && sec in 0..59) {
                val total=min*60+sec
                if (total > 86400 || (phase=="round" && total==0L)) e[phase+"Sec"]="La duración debe ser ${if(phase=="round") "1" else "0"}–86400 segundos"
                val w=warnings[phase]?.toIntOrNull()
                if (w == null || w !in 1..86400) e[phase+"Warning"]="Indica entre 1 y 86400 segundos"
                // El motor omite avisos que no caben; se conservan los límites de anticipación.
            }
        }
        if (!infinite && (rounds.toIntOrNull() ?: 0) !in 1..9999) e["rounds"]="Indica entre 1 y 9999 rounds"
        return e
    }
    fun draft(): RoutineDraft {
        require(errors().isEmpty()) { "Revisa los campos indicados" }
        fun duration(p:String)=times.getValue(p+"Min").toInt()*60+times.getValue(p+"Sec").toInt()
        fun alert(p:String)=alerts.getValue(p).copy(warningSeconds=warnings.getValue(p).toInt())
        return RoutineDraft(name.trim(),duration("preparation"),duration("round"),duration("rest"),
            if(infinite) null else rounds.toInt(),alert("preparation"),alert("round"),alert("rest"),finish)
    }
    companion object {
        fun from(r:Routine):RoutineForm {
            val c=r.config
            val durations=mapOf("preparation" to c.preparationSeconds,"round" to c.roundSeconds,"rest" to c.restSeconds)
            val alerts=mapOf("preparation" to c.preparationAlerts,"round" to c.roundAlerts,"rest" to c.restAlerts)
            return RoutineForm(r.reference.id,r.reference.revision,r.reference.name,
                durations.flatMap { (p,s)->listOf(p+"Min" to (s/60).toString(),p+"Sec" to (s%60).toString()) }.toMap(),
                (c.rounds?:3).toString(),c.rounds==null,alerts,alerts.mapValues { it.value.warningSeconds.toString() },c.finishSoundEnabled)
        }
    }
}
data class RoutinesUiState(val loading:Boolean=true,val routines:List<Routine> = emptyList(),
    val form:RoutineForm?=null,val busy:Boolean=false,val error:String?=null,val notice:String?=null,
    val delete:Routine?=null,val discard:Boolean=false,val page:String="training",
    val noticeKind:RoutineNoticeKind=RoutineNoticeKind.CATALOG,val appliedNoticeRoutine:RoutineReference?=null)

/** Estado de presentación retenido por ViewModel; operaciones nunca se disparan al renderizar. */
class RoutinesPresenter(private val repository:RoutineRepository,private val controller:SessionController,private val scope:CoroutineScope) {
    private val mutable=MutableStateFlow(RoutinesUiState())
    val state=mutable.asStateFlow()
    private val gate=Mutex()
    private var observer:Job?=null
    private var baseline:RoutineForm?=null
    private var exitPage:String?=null
    init { reload() }
    fun reload() { observer?.cancel(); observer=scope.launch {
        mutable.update { it.copy(loading=true,error=null) }
        try { repository.catalog.collect { c->mutable.update { it.copy(loading=false,routines=c.routines) } } }
        catch(e:CancellationException) { throw e }
        catch(e:Exception) { mutable.update { it.copy(loading=false,error="No se pudo leer el catálogo: ${e.message}") } }
    } }
    fun page(value:String) { if(value!=state.value.page) requestExit(value) }
    private fun open(form:RoutineForm) {
        if(state.value.busy || state.value.form!=null)return
        baseline=form;exitPage=null
        mutable.update { it.copy(form=form,error=null,notice=null,discard=false) }
    }
    fun create() = open(RoutineForm())
    fun edit(r:Routine) = open(RoutineForm.from(r))
    fun change(form:RoutineForm) { if(!state.value.busy) mutable.update { it.copy(form=form,error=null) } }
    fun cancel() = requestExit(state.value.page)
    private fun requestExit(destination:String) {
        if(state.value.busy)return
        val form=state.value.form
        if(form!=null && baseline?.let { form.equivalentTo(it) }!=true) {
            exitPage=destination
            mutable.update { it.copy(discard=true) }
        } else closeEditor(destination)
    }
    private fun closeEditor(destination:String) {
        baseline=null;exitPage=null
        mutable.update { it.copy(form=null,discard=false,page=destination,error=null) }
    }
    fun discard(yes:Boolean) {
        if(state.value.busy || !state.value.discard)return
        if(yes) closeEditor(exitPage ?: state.value.page)
        else { exitPage=null;mutable.update { it.copy(discard=false) } }
    }
    fun askDelete(r:Routine?) { if(!state.value.busy) mutable.update { it.copy(delete=r) } }
    private suspend fun operation(block:suspend ()->Unit) {
        if(!gate.tryLock())return
        mutable.update { it.copy(busy=true,error=null,notice=null,noticeKind=RoutineNoticeKind.CATALOG,appliedNoticeRoutine=null) }
        try { block() } catch(e:CancellationException) { throw e }
        catch(e:Exception) { mutable.update { it.copy(error="No se completó la operación: ${e.message}") } }
        finally { mutable.update { it.copy(busy=false) };gate.unlock() }
    }
    suspend fun save() = operation {
        val f=state.value.form ?: return@operation
        val draft=f.draft()
        if(f.id==null) repository.create(draft) else repository.edit(f.id,f.revision,draft)
        baseline=null;exitPage=null
        mutable.update { it.copy(form=null,notice="Rutina guardada. Pulsa Usar para aplicarla.") }
    }
    suspend fun duplicate(r:Routine) = operation {
        repository.duplicate(r.reference.id,r.reference.revision,r.reference.name.take(54)+" copia")
        mutable.update { it.copy(notice="Copia guardada; el entrenamiento no cambió.") }
    }
    suspend fun confirmDelete() = operation {
        val r=state.value.delete ?: return@operation
        repository.delete(r.reference.id,r.reference.revision)
        val applied=controller.state.value.routine?.id==r.reference.id
        mutable.update { it.copy(delete=null,notice=if(applied) "Rutina eliminada del catálogo. La configuración aplicada se conserva como copia independiente hasta que uses otra rutina." else "Rutina eliminada.") }
    }
    suspend fun use(r:Routine) = operation {
        val result=repository.use(r.reference.id,r.reference.revision,controller)
        if(!result.accepted) error(result.state.error ?: "No se pudo aplicar la rutina")
        mutable.update { it.copy(page="training",notice="Rutina aplicada. Pulsa Iniciar cuando estés listo.",
            noticeKind=RoutineNoticeKind.APPLIED,appliedNoticeRoutine=result.state.routine) }
    }
}

/** Dos columnas solo si hay espacio legible para campos y etiquetas. */
fun routineEditorTwoColumns(widthDp: Float, fontScale: Float) = widthDp >= 340f && fontScale <= 1.3f
