package com.example.boxingtimer.session

import kotlinx.coroutines.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class CompactSoundsTest {
    private val full = AvailableSounds(SoundClip.entries.toSet())

    @ParameterizedTest @EnumSource(SoundUse::class)
    fun `preview stop and selection are independent for each dialog category`(use: SoundUse) = runBlocking {
        var loads = 0
        val output = object : PreviewOutput {
            override fun prepare(clip: SoundClip, volume: Float, ready: () -> Unit, ended: () -> Unit, failed: () -> Unit) { loads++; ready() }
            override fun play() = true
            override fun stop() {}
        }
        val store = MemorySounds(); val p = SoundsPresenter(store, full); p.load(); p.open(use)
        val preview = SoundPreview(output, full) { true }; preview.visible(true)
        val choice = full.options(use).last()
        preview.play(choice, .7f)
        assertEquals(0, store.writes); assertEquals(SoundProfile(), p.state.value.profile)
        preview.stop(); assertNull(preview.state.value.sound)
        p.select(use, choice)
        assertEquals(1, loads); assertNull(preview.state.value.sound)
        assertEquals(SoundProfile().selecting(use, choice), store.profile)
        preview.play(choice, .7f); assertEquals(2, loads)
        preview.stop(); p.close()
        assertEquals(1, store.writes); assertNull(p.state.value.editing)
    }

    @Test fun `six summaries follow training order and preserve saved labels`() = runBlocking {
        val store = MemorySounds(alternativeSounds); val p = SoundsPresenter(store, full); p.load()
        val rows = p.state.value.categories(full)
        assertEquals(listOf(SoundUse.PREPARATION, SoundUse.ROUND, SoundUse.REST,
            SoundUse.WARNING, SoundUse.COUNTDOWN, SoundUse.FINISH), rows.map { it.use })
        rows.forEach { assertEquals(store.profile.choice(it.use), it.saved); assertTrue(it.available) }
        assertEquals(0, store.writes)
    }

    @ParameterizedTest @EnumSource(SoundUse::class)
    fun `open correct selector and cancel without modifying any preference`(use: SoundUse) = runBlocking {
        val store = MemorySounds(alternativeSounds); val p = SoundsPresenter(store, full); p.load()
        p.open(use); assertEquals(use, p.state.value.editing)
        assertTrue(full.options(use).all { use in it.uses })
        assertTrue(full.options(use).contains(p.state.value.profile.choice(use)))
        p.close(); p.close()
        assertNull(p.state.value.editing); assertEquals(alternativeSounds, store.profile); assertEquals(0, store.writes)
    }

    @ParameterizedTest @EnumSource(SoundUse::class)
    fun `selection updates summary and only chosen field then defaults restore summaries`(use: SoundUse) = runBlocking {
        val store = MemorySounds(); val p = SoundsPresenter(store, full); p.load(); p.open(use)
        val choice = full.options(use).last()
        p.select(use, choice)
        assertEquals(SoundProfile().selecting(use, choice), store.profile)
        assertEquals(choice, p.state.value.categories(full).single { it.use == use }.saved)
        assertEquals(use, p.state.value.editing)
        p.close(); assertEquals(choice, store.profile.choice(use))
        p.defaults(); assertEquals(crownoDefaults(), store.profile)
        assertTrue(p.state.value.categories(full).all { it.saved == crownoDefaults().choice(it.use) })
    }

    @Test fun `public summaries use CROWNO choices directly without rewriting them`() = runBlocking {
        val profile = SoundProfile(round = SoundChoice.CROWNO_BELL_ONE,
            preparation = SoundChoice.CROWNO_WHISTLE, warning = SoundChoice.CROWNO_ALERT)
        val store = MemorySounds(profile); val public = AvailableSounds(); val p = SoundsPresenter(store, public); p.load()
        val row = p.state.value.categories(public).single { it.use == SoundUse.ROUND }
        assertEquals(SoundChoice.CROWNO_BELL_ONE, row.saved); assertEquals(SoundChoice.CROWNO_BELL_ONE, row.effective)
        assertTrue(row.available)
        SoundUse.entries.forEach { assertTrue(public.options(it).none { c -> c.clip.privateResource }) }
        p.open(SoundUse.ROUND); p.close(); assertEquals(profile, store.profile); assertEquals(0, store.writes)
    }

    @Test fun `failed save leaves modal and selected summary intact`() = runBlocking {
        val store = MemorySounds(); val p = SoundsPresenter(store); p.load(); p.open(SoundUse.ROUND)
        store.failed = true; p.select(SoundUse.ROUND, SoundChoice.ASCENDING)
        assertNotNull(p.state.value.error); assertEquals(SoundUse.ROUND, p.state.value.editing)
        assertEquals(SoundChoice.HIGH, p.state.value.categories(AvailableSounds()).single { it.use == SoundUse.ROUND }.saved)
        p.close(); assertEquals(0, store.writes)
    }

    @Test fun `loading blocks opening and closing during save does not reopen dialog`() = runBlocking {
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
        val store = object : SoundPreferences {
            override suspend fun read() = SoundProfile()
            override suspend fun write(profile: SoundProfile) { entered.complete(Unit); release.await() }
        }
        val p = SoundsPresenter(store); p.open(SoundUse.ROUND); assertNull(p.state.value.editing)
        p.load(); p.open(SoundUse.ROUND)
        val saving = launch { p.select(SoundUse.ROUND, SoundChoice.DESCENDING) }
        entered.await(); p.open(SoundUse.REST); assertEquals(SoundUse.ROUND, p.state.value.editing)
        p.close(); release.complete(Unit); saving.join()
        assertNull(p.state.value.editing); assertEquals(SoundChoice.DESCENDING, p.state.value.profile.round)
    }

    @Test fun `preview and stop leave selector preferences unchanged and invalidate callbacks`() = runBlocking {
        var onReady: () -> Unit = {}; var played = 0
        val output = object : PreviewOutput {
            override fun prepare(clip: SoundClip, volume: Float, ready: () -> Unit, ended: () -> Unit, failed: () -> Unit) { onReady = ready }
            override fun play(): Boolean { played++; return true }
            override fun stop() {}
        }
        val store = MemorySounds(); val p = SoundsPresenter(store); p.load(); p.open(SoundUse.ROUND)
        val preview = SoundPreview(output) { true }; preview.visible(true); preview.play(SoundChoice.HIGH, .7f)
        preview.stop(); p.close(); onReady()
        assertEquals(0, played); assertEquals(0, store.writes); assertEquals(SoundProfile(), store.profile)
    }
}
