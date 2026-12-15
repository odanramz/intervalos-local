package com.example.boxingtimer.session

/** Sin contenido del usuario, sin disco/red. Máximo 128 sucesos técnicos por proceso. */
data class AudioDiagnostic(val atMillis: Long, val kind: String, val generation: Long?, val code: Int?)
class AudioDiagnostics(private val now: () -> Long) {
    private val entries = ArrayDeque<AudioDiagnostic>()
    @Synchronized fun record(kind: String, generation: Long? = null, code: Int? = null) {
        if (entries.size == 128) entries.removeFirst()
        entries.addLast(AudioDiagnostic(now(), kind, generation, code))
    }
    @Synchronized fun snapshot(): List<AudioDiagnostic> = entries.toList()
}

/** Valores estables de AudioManager; no interpreta qué otra aplicación los causó. */
fun currentFocusLoss(change: Int, generation: Long, current: Long, held: Boolean): Boolean =
    held && generation == current && change in -3..-1
