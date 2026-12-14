package cl.homeguard.app

import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.central.HomeState
import cl.homeguard.app.net.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class ProtocolTest {
    @Test fun estadoIdaYVuelta() {
        val s = HomeState(mode = AlarmMode.ALARMA, doorOpen = true, ir = true, alarmCause = "Sensor IR")
        val line = Protocol.state(s, 123).toString()
        val back = Protocol.parseState(Protocol.parse(line)!!)
        assertEquals(s, back)
    }

    @Test fun sinCausaQuedaNull() {
        val back = Protocol.parseState(Protocol.parse(Protocol.state(HomeState(), 1).toString())!!)
        assertNull(back.alarmCause)
    }

    @Test fun rechazaBasura() {
        assertNull(Protocol.parse("no es json"))
        assertNull(Protocol.parse("{\"sin\":\"tipo\"}"))
        assertNull(Protocol.parse("{\"t\":\"" + "x".repeat(5000) + "\"}"))
    }

    @Test fun estadoDelPuenteArduino() {
        val m = Protocol.parse("{\"t\":\"state\",\"uno\":true,\"mode\":\"SALIENDO\",\"door\":false,\"ir\":true,\"pir\":false,\"exit\":5,\"cause\":null,\"det\":2,\"pirwarm\":0,\"siren\":false,\"up\":99,\"ts\":1000}")!!
        val home = Protocol.parseState(m)
        assertEquals(AlarmMode.SALIENDO, home.mode)
        assertEquals(5, home.exitSecondsLeft)
        val t = Protocol.parseTelemetry(m)!!
        assertTrue(t.unoConnected)
        assertEquals(2, t.detections)
        assertEquals(1000L, t.dataTs)
    }

    @Test fun estadoDeTelefonoSinTelemetria() {
        assertNull(Protocol.parseTelemetry(Protocol.state(HomeState(), 1)))
    }

    @Test fun configuracionDelArduino() {
        val c = Protocol.parseConfig(Protocol.parse("{\"t\":\"config\",\"margen\":15,\"sirena\":0,\"ir\":1,\"pir\":0,\"envio\":3}")!!)
        assertEquals(15, c.exitDelay)
        assertEquals(0, c.sirenSeconds)
        assertTrue(c.useIr)
        assertFalse(c.usePir)
        assertEquals(3, c.sendInterval)
        val cmd = Protocol.config("margen", "20")
        assertEquals("config", cmd.getString("t"))
        assertEquals("margen", cmd.getString("key"))
        assertEquals("20", cmd.getString("value"))
    }
}
