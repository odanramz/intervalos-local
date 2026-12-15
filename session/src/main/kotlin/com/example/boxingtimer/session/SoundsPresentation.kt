package com.example.boxingtimer.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.update

data class SoundsUiState(val loading: Boolean = true, val busy: Boolean = false,
    val profile: SoundProfile = SoundProfile(), val error: String? = null, val notice: String? = null,
    val editing: SoundUse? = null)

fun SoundsUiState.canRestoreDefaults() = !loading && !busy && profile != crownoDefaults()

data class SoundCategorySummary(val use: SoundUse, val saved: SoundChoice, val effective: SoundChoice) {
    val available: Boolean get() = saved == effective
}

fun SoundsUiState.categories(catalog: AvailableSounds): List<SoundCategorySummary> =
    listOf(SoundUse.PREPARATION, SoundUse.ROUND, SoundUse.REST, SoundUse.WARNING, SoundUse.COUNTDOWN, SoundUse.FINISH)
        .map { SoundCategorySummary(it, profile.choice(it), catalog.resolve(profile.choice(it), it)) }

/** Guardado explícito por selección: no inicia sesiones ni modifica su perfil aplicado. */
class SoundsPresenter(private val preferences: SoundPreferences, private val catalog: AvailableSounds = AvailableSounds()) {
    private val gate = Mutex()
    private val mutable = MutableStateFlow(SoundsUiState())
    val state = mutable.asStateFlow()

    fun open(use: SoundUse) {
        mutable.update { if (it.loading || it.busy) it else it.copy(editing = use) }
    }
    fun close() { mutable.update { it.copy(editing = null) } }

    suspend fun load() {
        if (!gate.tryLock()) return
        mutable.update { it.copy(loading = true, error = null) }
        try {
            val profile = preferences.read().also { it.validate() }
            mutable.update { it.copy(profile = profile, loading = false,
                notice = if (catalog.effective(profile) != profile)
                    "Hay sonidos privados no disponibles en esta compilación. Se usarán los predeterminados para esos eventos; la preferencia guardada se conserva."
                else null) }
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { mutable.update { it.copy(error = "No se pudieron leer los sonidos: ${e.message}") } }
        finally { gate.unlock() }
    }
    suspend fun select(use: SoundUse, choice: SoundChoice) = save {
        require(catalog.contains(choice)) { "Este sonido no está disponible" }
        it.selecting(use, choice)
    }
    suspend fun defaults() = save { crownoDefaults() }
    private suspend fun save(change: (SoundProfile) -> SoundProfile) {
        if (state.value.loading || !gate.tryLock()) return
        mutable.update { it.copy(busy = true, error = null, notice = null) }
        try {
            val next = change(state.value.profile).also { it.validate() }
            preferences.write(next)
            mutable.update { it.copy(profile = next, notice = "Sonidos guardados para sesiones nuevas.") }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { mutable.update { it.copy(error = "No se guardó el cambio: ${e.message}. Se conserva la selección anterior.") } }
        finally { mutable.update { it.copy(busy = false) }; gate.unlock() }
    }
}
