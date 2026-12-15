package com.example.boxingtimer.session

enum class SoundUse(val label: String) {
    ROUND("Inicio de round"), REST("Inicio de descanso"), FINISH("Finalización"),
    PREPARATION("Inicio de preparación"), WARNING("Advertencia de 10 segundos"), COUNTDOWN("Cuenta regresiva (3, 2, 1)"),
}

/** IDs estables: nunca persistir ordinales ni identificadores Android R.raw. */
enum class SoundChoice(val id: String, val label: String, val clip: SoundClip, val uses: Set<SoundUse>) {
    HIGH("own.high.v1", "Tono alto", SoundClip.ROUND, transitions),
    DESCENDING("own.descending.v1", "Tono grave", SoundClip.REST, transitions),
    ASCENDING("own.ascending.v1", "Señal de cierre", SoundClip.FINISH, transitions),
    PREPARATION("own.preparation.v1", "Tono de preparación", SoundClip.PREPARATION, setOf(SoundUse.PREPARATION)),
    TRIPLE("own.triple.v1", "Tres pitidos rápidos", SoundClip.WARNING, setOf(SoundUse.WARNING)),
    SINGLE("own.single.v1", "Pitido individual", SoundClip.COUNTDOWN, setOf(SoundUse.COUNTDOWN)),
    CROWNO_WHISTLE("crowno.whistle.v1", "Señal corta", SoundClip.CROWNO_WHISTLE, transitions + setOf(SoundUse.PREPARATION, SoundUse.COUNTDOWN)),
    CROWNO_BELL_ONE("crowno.bell1.v1", "Pulso largo", SoundClip.CROWNO_BELL_ONE, transitions),
    CROWNO_BELL_THREE("crowno.bell3.v1", "Tres pulsos largos", SoundClip.CROWNO_BELL_THREE, transitions),
    CROWNO_ALERT("crowno.warning.v1", "Alerta sostenida", SoundClip.CROWNO_ALERT, transitions + SoundUse.WARNING),
    CROWNO_BUZZER("crowno.buzzer.v1", "Zumbador", SoundClip.CROWNO_BUZZER, transitions);

    companion object {
        fun fromId(id: String): SoundChoice = entries.singleOrNull { it.id == id }
            ?: throw IllegalArgumentException("Sonido desconocido: $id")
        fun options(use: SoundUse) = AvailableSounds().options(use)
        fun readCompatible(id: String, use: SoundUse): SoundChoice {
            val legacy = mapOf("local.btp.alert.v1" to CROWNO_ALERT, "local.btp.bell1.v1" to CROWNO_BELL_ONE,
                "local.btp.bell2.v1" to CROWNO_BELL_THREE, "local.btp.bell3.v1" to CROWNO_BELL_THREE,
                "local.btp.buzzer.v1" to CROWNO_BUZZER, "local.btp.horn.v1" to CROWNO_BUZZER,
                "local.btp.warning.v1" to CROWNO_ALERT, "local.btp.whistle.v1" to CROWNO_WHISTLE,
                "local.btp.short.v1" to CROWNO_WHISTLE)[id]
            if (legacy != null) return if (use in legacy.uses) legacy else crownoDefaults().choice(use)
            val known = entries.singleOrNull { it.id == id } ?: return SoundProfile().choice(use)
            require(use in known.uses) { "Sonido incompatible con $use" }
            return known
        }
    }
}

private val transitions = setOf(SoundUse.ROUND, SoundUse.REST, SoundUse.FINISH)

/** Disponibilidad inmutable de esta compilación; el catálogo público siempre funciona solo. */
class AvailableSounds(privateClips: Set<SoundClip> = emptySet()) {
    val clips: Set<SoundClip> = SoundClip.entries.filter { !it.privateResource || it in privateClips }.toSet()
    fun contains(choice: SoundChoice) = choice.clip in clips
    fun options(use: SoundUse) = SoundChoice.entries.filter { use in it.uses && contains(it) }
    fun resolve(choice: SoundChoice, use: SoundUse): SoundChoice =
        if (contains(choice) && use in choice.uses) choice else SoundProfile().choice(use)
    fun effective(profile: SoundProfile) = SoundProfile(resolve(profile.round, SoundUse.ROUND),
        resolve(profile.rest, SoundUse.REST), resolve(profile.finish, SoundUse.FINISH),
        resolve(profile.preparation, SoundUse.PREPARATION), resolve(profile.warning, SoundUse.WARNING),
        resolve(profile.countdown, SoundUse.COUNTDOWN))
}

/** Una sola limpieza al finalizar, no un temporizador del entrenamiento. Máximo actual 3477 ms. */
fun completionAudioGraceMillis(state: SessionState, catalog: AvailableSounds): Long {
    if (!state.config.finishSoundEnabled || state.volume == 0f) return 800L
    val duration = catalog.resolve(state.sounds.finish, SoundUse.FINISH).clip.durationMillis
    return (duration + 150L).coerceIn(800L, 5_000L)
}

data class SoundProfile(
    val round: SoundChoice = SoundChoice.HIGH,
    val rest: SoundChoice = SoundChoice.DESCENDING,
    val finish: SoundChoice = SoundChoice.ASCENDING,
    val preparation: SoundChoice = SoundChoice.PREPARATION,
    val warning: SoundChoice = SoundChoice.TRIPLE,
    val countdown: SoundChoice = SoundChoice.SINGLE,
) {
    val extended: Boolean get() = preparation != SoundChoice.PREPARATION || warning != SoundChoice.TRIPLE || countdown != SoundChoice.SINGLE
    fun validate() {
        require(SoundUse.ROUND in round.uses && SoundUse.REST in rest.uses && SoundUse.FINISH in finish.uses &&
            SoundUse.PREPARATION in preparation.uses && SoundUse.WARNING in warning.uses && SoundUse.COUNTDOWN in countdown.uses) {
            "El sonido no es compatible con este evento"
        }
    }
    fun choice(use: SoundUse) = when (use) {
        SoundUse.ROUND -> round; SoundUse.REST -> rest; SoundUse.FINISH -> finish
        SoundUse.PREPARATION -> preparation
        SoundUse.WARNING -> warning
        SoundUse.COUNTDOWN -> countdown
    }
    fun selecting(use: SoundUse, choice: SoundChoice): SoundProfile {
        require(use in choice.uses) { "Sonido incompatible" }
        return when (use) {
            SoundUse.ROUND -> copy(round = choice)
            SoundUse.REST -> copy(rest = choice)
            SoundUse.FINISH -> copy(finish = choice)
            SoundUse.PREPARATION -> copy(preparation = choice)
            SoundUse.WARNING -> copy(warning = choice)
            SoundUse.COUNTDOWN -> copy(countdown = choice)
        }.also { it.validate() }
    }
}

/** Nuevas instalaciones/restauración explícita; SoundProfile() preserva los defaults históricos v1/v2. */
fun crownoDefaults() = SoundProfile(SoundChoice.CROWNO_BELL_ONE, SoundChoice.CROWNO_BELL_THREE,
    SoundChoice.CROWNO_BUZZER, SoundChoice.CROWNO_WHISTLE, SoundChoice.CROWNO_ALERT, SoundChoice.CROWNO_WHISTLE)
