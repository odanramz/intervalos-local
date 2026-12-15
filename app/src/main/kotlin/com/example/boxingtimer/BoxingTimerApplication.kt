package com.example.boxingtimer

import android.app.Activity
import android.app.Application
import android.os.Bundle

class BoxingTimerApplication : Application() {
    val branding = com.example.boxingtimer.session.LaunchBranding(android.os.Process.getStartUptimeMillis())
    fun claimBranding(launcher:Boolean, restored:Boolean, history:Boolean) =
        branding.claim(launcher,restored,history,runtime.isInitialized())
    private val runtime = lazy { SessionRuntime(this) }
    val sessions: SessionRuntime get() = runtime.value

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) { started++ }
            override fun onActivityStopped(activity: Activity) {
                started = (started - 1).coerceAtLeast(0)
                if (started == 0 && !activity.isChangingConfigurations && runtime.isInitialized() && !sessions.serviceAttached) {
                    sessions.pauseForInterruption()
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
