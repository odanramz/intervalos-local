package com.example.boxingtimer.session

import com.example.boxingtimer.engine.TrainingConfig
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RoutineDurationPresentationTest {
    @Test fun `two minute routine excludes final rest`() {
        val c=TrainingConfig(15,45,15,2)
        assertEquals(120000L,c.totalMillis)
        assertEquals("Duración total estimada: 2:00",c.durationDescription())
    }
    @Test fun `single round has no rests`() {
        assertEquals("Duración total estimada: 1:00",TrainingConfig(15,45,86400,1).durationDescription())
    }
    @Test fun `infinite duration is explicit`() {
        assertEquals("Duración indefinida",TrainingConfig(rounds=null).durationDescription())
    }
    @Test fun `maximum duration does not overflow or wrap hours`() {
        val c=TrainingConfig(86400,86400,86400,9999)
        assertEquals(1727827200000L,c.totalMillis)
        assertEquals("Duración total estimada: 479952:00:00",c.durationDescription())
    }
    @Test fun `hour boundary and minimum duration remain readable`() {
        assertEquals("Duración total estimada: 1:00:01",TrainingConfig(0,3601,0,1).durationDescription())
        assertEquals("Duración total estimada: 0:01",TrainingConfig(0,1,0,1).durationDescription())
    }
}
