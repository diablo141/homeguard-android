package cl.homeguard.app

import cl.homeguard.app.central.AlarmEngine
import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.central.Sensor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmEngineTest {
    private var now = 0L
    private val events = mutableListOf<String>()
    private val engine = AlarmEngine(clock = { now }, exitDelayMs = 8_000) { type, _ -> events += type }

    @Test fun armaConMargenDeSalida() {
        assertTrue(engine.arm("pablo"))
        assertEquals(AlarmMode.SALIENDO, engine.state.mode)
        assertEquals(8, engine.state.exitSecondsLeft)
        now = 3_500; engine.tick()
        assertEquals(5, engine.state.exitSecondsLeft)
        now = 8_000; engine.tick()
        assertEquals(AlarmMode.ARMADO, engine.state.mode)
    }

    @Test fun sensorDuranteMargenNoDispara() {
        engine.arm("pablo")
        engine.sensor(Sensor.PIR, true)
        assertEquals(AlarmMode.SALIENDO, engine.state.mode)
    }

    @Test fun sensorArmadoDisparaAlarma() {
        engine.arm("pablo"); now = 9_000; engine.tick()
        engine.sensor(Sensor.IR, true)
        assertEquals(AlarmMode.ALARMA, engine.state.mode)
        assertEquals("Sensor IR", engine.state.alarmCause)
        assertTrue(engine.disarm("pablo"))
        assertEquals(AlarmMode.DESARMADO, engine.state.mode)
        assertEquals(listOf("ARMADO", "ARMADO", "ALARMA", "DESARMADO"), events)
    }

    @Test fun panicoDisparaAunqueEsteDesarmado() {
        engine.sensor(Sensor.PANICO, true)
        assertEquals(AlarmMode.ALARMA, engine.state.mode)
    }

    @Test fun sensorDesarmadoSoloRegistra() {
        engine.sensor(Sensor.PIR, true)
        assertEquals(AlarmMode.DESARMADO, engine.state.mode)
        assertTrue(engine.state.pir)
        assertEquals(listOf("SENSOR"), events)
    }

    @Test fun puertaEsIndependiente() {
        engine.toggleDoor("pablo")
        assertTrue(engine.state.doorOpen)
        assertEquals(AlarmMode.DESARMADO, engine.state.mode)
        assertFalse(engine.disarm("pablo"))
    }
}
