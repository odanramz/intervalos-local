package com.example.boxingtimer.ui.sounds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.boxingtimer.SessionRuntime
import com.example.boxingtimer.session.*
import kotlinx.coroutines.launch

class SoundsViewModel(private val runtime: SessionRuntime) : ViewModel() {
    val master = runtime.audioMaster.state
    fun setSoundsEnabled(value: Boolean) { runtime.scope.launch { runtime.audioMaster.setEnabled(value) } }
    fun retryMaster() { runtime.scope.launch { runtime.audioMaster.load() } }
    val catalog = runtime.soundCatalog
    val presenter = SoundsPresenter(runtime.soundPreferences, catalog)
    val preview = runtime.soundPreview.state
    init { reload() }
    fun reload() { viewModelScope.launch { presenter.load() } }
    fun select(use: SoundUse, choice: SoundChoice) { viewModelScope.launch { presenter.select(use, choice) } }
    fun defaults() { viewModelScope.launch { presenter.defaults() } }
    fun listen(choice: SoundChoice) { runtime.soundPreview.play(choice, runtime.controller.state.value.volume) }
    fun visible(value: Boolean) { runtime.soundPreview.visible(value) }
    fun closeSelector() { runtime.soundPreview.stop(); presenter.close() }
    fun stopPreview() { runtime.soundPreview.stop() }
    override fun onCleared() { runtime.soundPreview.visible(false) }
}
