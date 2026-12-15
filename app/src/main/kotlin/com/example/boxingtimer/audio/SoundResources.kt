package com.example.boxingtimer.audio

import android.content.Context
import com.example.boxingtimer.R
import com.example.boxingtimer.session.AvailableSounds
import com.example.boxingtimer.session.SoundClip

/** Solo los recursos incorporados explícitamente por Gradle pueden aparecer en el catálogo. */
internal class SoundResources(context: Context) {
    val ids: Map<SoundClip, Int> = buildMap {
        put(SoundClip.WARNING, R.raw.warning_triple); put(SoundClip.COUNTDOWN, R.raw.countdown)
        put(SoundClip.PREPARATION, R.raw.preparation); put(SoundClip.ROUND, R.raw.round_start)
        put(SoundClip.REST, R.raw.rest_start); put(SoundClip.FINISH, R.raw.finish)
        put(SoundClip.CROWNO_WHISTLE, R.raw.signal_short)
        put(SoundClip.CROWNO_BELL_ONE, R.raw.signal_long)
        put(SoundClip.CROWNO_BELL_THREE, R.raw.signal_triple)
        put(SoundClip.CROWNO_ALERT, R.raw.signal_alert)
        put(SoundClip.CROWNO_BUZZER, R.raw.signal_buzz)

    }
    val catalog = AvailableSounds()
}
