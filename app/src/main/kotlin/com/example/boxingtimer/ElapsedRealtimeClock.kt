package com.example.boxingtimer

import android.os.SystemClock
import com.example.boxingtimer.engine.MonotonicClock

/** Incluye el tiempo transcurrido mientras el dispositivo está suspendido. */
object ElapsedRealtimeClock : MonotonicClock {
    override fun nowMillis(): Long = SystemClock.elapsedRealtime()
}
