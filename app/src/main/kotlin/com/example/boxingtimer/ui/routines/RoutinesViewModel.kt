package com.example.boxingtimer.ui.routines
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.boxingtimer.SessionRuntime
import com.example.boxingtimer.session.*
import kotlinx.coroutines.launch
class RoutinesViewModel(runtime:SessionRuntime):ViewModel() {
    val presenter=RoutinesPresenter(runtime.routines,runtime.controller,viewModelScope)
    fun save() { viewModelScope.launch { presenter.save() } }
    fun use(r:Routine) { viewModelScope.launch { presenter.use(r) } }
    fun duplicate(r:Routine) { viewModelScope.launch { presenter.duplicate(r) } }
    fun delete() { viewModelScope.launch { presenter.confirmDelete() } }
}
