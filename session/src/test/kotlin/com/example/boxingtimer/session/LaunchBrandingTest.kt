package com.example.boxingtimer.session

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import com.example.boxingtimer.engine.*

class LaunchBrandingTest {
    private val ready=SessionState(initialized=true)
    @Test fun `cold launcher waits for recovery before showing logo`() {
        val b=LaunchBranding(100)
        assertTrue(b.claim(true,false,false,false))
        assertEquals(BrandFrame.WAITING,b.frame(true,200,SessionState(),false))
        assertEquals(BrandFrame.LOGO,b.frame(true,300,ready,false))
        assertEquals(BrandFrame.CONTENT,b.frame(true,1600,ready,false))
    }
    @Test fun `native time and slow initialization are not followed by another delay`() {
        val b=LaunchBranding(100)
        assertEquals(400,b.remaining(1200))
        assertEquals(BrandFrame.CONTENT,b.frame(true,1700,SessionState(),false))
        assertEquals(BrandFrame.CONTENT,b.frame(true,1800,ready,false))
    }
    @Test fun `history notification configuration and prior runtime skip`() {
        for(args in listOf(listOf(false,false,false,false),listOf(true,true,false,false),listOf(true,false,true,false),listOf(true,false,false,true))) {
            assertFalse(LaunchBranding(0).claim(args[0],args[1],args[2],args[3]))
        }
    }
    @Test fun `only first activity can claim and leaving cancels permanently`() {
        val b=LaunchBranding(0);assertTrue(b.claim(true,false,false,false));b.cancel()
        assertFalse(b.claim(true,false,false,false));assertEquals(BrandFrame.CONTENT,b.frame(true,100,ready,false))
    }
    @Test fun `active paused and recovered snapshots get immediate content`() {
        val clock=FakeClock(0);val e=TrainingEngine(TrainingConfig(),clock)
        val active=e.start().snapshot;val paused=e.pause().snapshot
        for(snapshot in listOf(active,paused)) {
            val b=LaunchBranding(0)
            assertEquals(BrandFrame.CONTENT,b.frame(true,100,ready.copy(training=snapshot),false))
            assertEquals(BrandFrame.CONTENT,b.frame(true,110,ready,false))
        }
    }
    @Test fun `attached service or recovery error cannot be hidden`() {
        assertEquals(BrandFrame.CONTENT,LaunchBranding(0).frame(true,100,ready,true))
        assertEquals(BrandFrame.CONTENT,LaunchBranding(0).frame(true,100,ready.copy(error="read failed"),false))
    }
}
