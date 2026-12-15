package com.example.boxingtimer

import android.content.Context
import com.example.boxingtimer.audio.SoundPoolOutput
import com.example.boxingtimer.audio.SoundPreviewOutput
import com.example.boxingtimer.audio.SoundResources
import com.example.boxingtimer.session.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Contenedor de proceso, creado una sola vez por BoxingTimerApplication. */
class SessionRuntime internal constructor(context: Context) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = DataStoreSessionStore.create(File(context.filesDir, "sessions/training.bin"))
    val routines = RoutineRepository.create(File(context.filesDir, "routines/catalog.bin"))
    val soundPreferences = DataStoreSoundPreferences.create(File(context.filesDir, "sounds/preferences.bin"))
    private val soundResources = SoundResources(context)
    val soundCatalog = soundResources.catalog
    val audioGate = AudioGate()
    private val masterStore = DataStoreAudioMaster.create(File(context.filesDir, "audio/settings.bin"))
    val soundPreview = SoundPreview(GatedPreviewOutput(SoundPreviewOutput(context, soundResources), audioGate), soundCatalog) { previewAllowed() && audioGate.enabled() }
    val audioMaster = AudioMaster(masterStore, audioGate) { soundPreview.stop() }
    @Volatile private var serviceOwner: String? = null
    val serviceAttached: Boolean get() = serviceOwner != null
    private val mutableServiceAttached = MutableStateFlow(false)
    val serviceAttachment = mutableServiceAttached.asStateFlow()
    internal fun ownsService(owner: String): Boolean = serviceOwner == owner
    val notificationActions = NotificationActions()
    private val mutableServiceMessage = MutableStateFlow<String?>(null)
    val serviceMessage = mutableServiceMessage.asStateFlow()
    val audioDiagnostics = AudioDiagnostics { ElapsedRealtimeClock.nowMillis() }
    private val output: SoundPoolOutput = SoundPoolOutput(context,
        onFocusLost = { epoch -> scope.launch { controller.audioInterrupted(epoch) } },
        diagnostics = audioDiagnostics,
        audioAllowed = { serviceAttached }, resources = soundResources)
    val controller: SessionController = SessionController(ElapsedRealtimeClock, store, CueAudioPlayer(GatedSampleOutput(output, audioGate), ElapsedRealtimeClock, soundCatalog), scope,
        diagnostics = audioDiagnostics,
        completionCleanupFinished = { !mutableServiceAttached.value },
        nextSounds = { soundPreferences.read() })

    private fun previewAllowed(): Boolean = controller.state.value.canPreviewSounds(serviceAttached)

    init { scope.launch { audioMaster.load() }; scope.launch { controller.initialize() } }

    @Synchronized internal fun attachService(owner: String) {
        serviceOwner = owner
        soundPreview.stop() // Antes de cargar/reproducir audio del entrenamiento; bloquea callbacks tardíos.
        mutableServiceAttached.value = true
        mutableServiceMessage.value = null
    }
    @Synchronized internal fun detachService(owner: String) {
        if (serviceOwner == owner) {
            output.stopAndAbandonFocus()
            serviceOwner = null
            mutableServiceAttached.value = false
        }
    }
    fun reportService(message: String?) { mutableServiceMessage.value = message }

    fun pauseForInterruption(epoch: AudioEpoch? = controller.state.value.audioEpoch) {
        scope.launch { controller.interrupt(epoch) }
    }

    suspend fun close() {
        soundPreview.visible(false)
        controller.close()
        store.close()
        routines.close()
        soundPreferences.close()
        masterStore.close()
        scope.cancel()
    }
}
