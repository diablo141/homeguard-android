package cl.homeguard.app

import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.central.HomeState
import cl.homeguard.app.net.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
