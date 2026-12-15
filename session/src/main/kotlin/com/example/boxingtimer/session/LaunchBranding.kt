package com.example.boxingtimer.session

import com.example.boxingtimer.engine.SessionStatus

/** Solo presentación; el reloj se inyecta y nunca se ordena nada al controlador. */
class LaunchBranding(private val processStarted: Long) {
    private var claimed = false
    private var cancelled = false
    fun claim(launcher: Boolean, restored: Boolean, fromHistory: Boolean, runtimeExisted: Boolean): Boolean {
        if (claimed) return false
        claimed = true
        return launcher && !restored && !fromHistory && !runtimeExisted
    }
    fun cancel() { cancelled = true }
    fun remaining(now: Long): Long = if(cancelled) 0 else (1500L - (now-processStarted).coerceAtLeast(0)).coerceAtLeast(0)
    fun frame(eligible:Boolean, now:Long, state:SessionState, attached:Boolean): BrandFrame {
        if(!eligible || remaining(now)==0L || attached || state.closed || state.error!=null ||
            state.training?.status in listOf(SessionStatus.RUNNING,SessionStatus.PAUSED,SessionStatus.COMPLETED)) {
            cancel(); return BrandFrame.CONTENT
        }
        return if(state.initialized) BrandFrame.LOGO else BrandFrame.WAITING
    }
}
enum class BrandFrame { WAITING, LOGO, CONTENT }
