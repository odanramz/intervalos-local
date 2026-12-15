package com.example.boxingtimer.session

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class EditorPolishTest {
    @Test fun `untouched blank name has no visible error but cannot save`() {
        val f=RoutineForm()
        assertNull(f.visibleNameError(false))
        assertNotNull(f.errors()["name"])
        assertThrows<IllegalArgumentException>{f.draft()}
        assertEquals("Escribe un nombre para la rutina",f.visibleNameError(true))
    }
    @Test fun `name errors are specific and valid names clear them`() {
        assertEquals("El nombre no puede superar 60 caracteres",RoutineForm(name="a".repeat(61)).visibleNameError(true))
        assertEquals("El nombre no puede contener caracteres de control",RoutineForm(name="a\u0000b").visibleNameError(true))
        assertNull(RoutineForm(name="a".repeat(60)).visibleNameError(true))
        assertNull(RoutineForm(name="Pesas").visibleNameError(true))
    }
    @Test fun `outer spaces preserve existing normalization and storage restrictions`() {
        val f=RoutineForm(name="  Pesas  ")
        assertNull(f.visibleNameError(true));assertEquals("Pesas",f.draft().name)
        assertThrows<IllegalArgumentException>{validateRoutineName("  Pesas  ")}
        assertNotNull(RoutineForm(name="   ").visibleNameError(true))
    }
    @ParameterizedTest @ValueSource(strings=["preparation","round","rest"])
    fun `dialog edits are provisional and isolated to chosen phase`(phase:String) {
        val original=RoutineForm(name="Pesas")
        val proposed=original.withDurationInput(phase,"123","45")
        assertEquals("123",proposed.times[phase+"Min"])
        assertEquals("45",proposed.times[phase+"Sec"])
        assertEquals(original,proposed.copy(times=original.times))
        assertEquals(original.times.filterKeys{!it.startsWith(phase)},proposed.times.filterKeys{!it.startsWith(phase)})
        // Cancelar descarta proposed. Aplicar entrega la copia; no hay repositorio ni guardado.
        assertEquals(RoutineForm(name="Pesas"),original)
        assertTrue(proposed.errors().isEmpty())
    }
    @ParameterizedTest @ValueSource(strings=["","-1","60","999999999999999999999","texto"])
    fun `invalid seconds remain unchanged and cannot be applied`(value:String) {
        val f=RoutineForm(name="A").withDurationInput("round","1",value)
        assertEquals(value,f.times["roundSec"]);assertNotNull(f.errors()["roundSec"])
    }
    @Test fun `duration limits stay unchanged including more than 99 minutes`() {
        val f=RoutineForm(name="A")
        assertTrue(f.withDurationInput("round","1440","0").errors().isEmpty())
        assertNotNull(f.withDurationInput("round","1440","1").errors()["roundSec"])
        assertNotNull(f.withDurationInput("round","1441","0").errors()["roundMin"])
        assertNotNull(f.withDurationInput("round","","0").errors()["roundMin"])
        assertTrue(f.withDurationInput("round","123","59").errors().isEmpty())
        assertNotNull(f.withDurationInput("round","0","0").errors()["roundSec"])
        assertTrue(f.withDurationInput("preparation","0","0").errors().isEmpty())
        assertTrue(f.withDurationInput("rest","0","0").errors().isEmpty())
        assertThrows<IllegalArgumentException>{f.withDurationInput("other","1","0")}
    }
    @Test fun `master status is concise without changing master state`() {
        assertEquals("Los sonidos están activados",audioMasterStatusText(true))
        assertEquals("Modo silencioso: el entrenamiento continúa sin sonidos",audioMasterStatusText(false))
    }
    @Test fun `expansion descriptions distinguish both states`() {
        assertEquals("Expandir avisos",alertsExpansionDescription(false))
        assertEquals("Contraer avisos",alertsExpansionDescription(true))
    }
}
