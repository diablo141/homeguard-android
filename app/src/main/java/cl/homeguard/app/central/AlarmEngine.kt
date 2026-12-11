package cl.homeguard.app.central

/** Estados de la alarma, los mismos del Arduino Uno: DESARMADO, SALIENDO (margen de salida), ARMADO y ALARMA. */
enum class AlarmMode { DESARMADO, SALIENDO, ARMADO, ALARMA }

/** Sensores del sistema. IR = sensor de obstáculos, PIR = movimiento, PANICO = botón de pánico. */
enum class Sensor { IR, PIR, PANICO }

data class HomeState(
    val mode: AlarmMode = AlarmMode.DESARMADO,
    val doorOpen: Boolean = false,
    val ir: Boolean = false,
    val pir: Boolean = false,
    val exitSecondsLeft: Int = 0,
    val alarmCause: String? = null,
)

/**
 * Máquina de estados de la central. No depende de Android, así se prueba en el PC.
 * Cada cambio se informa con [onEvent] (tipo, detalle) para guardarlo en el historial y avisar a los controles.
 */
class AlarmEngine(
    private val clock: () -> Long = System::currentTimeMillis,
    private val exitDelayMs: Long = 8_000,
    private val onEvent: (type: String, detail: String) -> Unit = { _, _ -> },
) {
    var state = HomeState()
        private set
    private var exitUntil = 0L

    @Synchronized
    fun arm(by: String): Boolean {
        if (state.mode != AlarmMode.DESARMADO) return false
        exitUntil = clock() + exitDelayMs
        state = state.copy(mode = AlarmMode.SALIENDO, exitSecondsLeft = secondsLeft(), alarmCause = null)
        onEvent("ARMADO", "Armado por $by, margen de salida ${exitDelayMs / 1000} s")
        return true
    }

    @Synchronized
    fun disarm(by: String): Boolean {
        if (state.mode == AlarmMode.DESARMADO) return false
        val wasAlarm = state.mode == AlarmMode.ALARMA
        state = state.copy(mode = AlarmMode.DESARMADO, exitSecondsLeft = 0, alarmCause = null)
        onEvent("DESARMADO", if (wasAlarm) "Alarma detenida por $by" else "Desarmado por $by")
        return true
    }

    @Synchronized
    fun toggleDoor(by: String) {
        state = state.copy(doorOpen = !state.doorOpen)
        onEvent("PUERTA", (if (state.doorOpen) "Puerta abierta" else "Puerta cerrada") + " por $by")
    }

    /** Un sensor cambió. Si la alarma está ARMADA y el sensor se activa, dispara la ALARMA. */
    @Synchronized
    fun sensor(sensor: Sensor, active: Boolean) {
        state = when (sensor) {
            Sensor.IR -> state.copy(ir = active)
            Sensor.PIR -> state.copy(pir = active)
            Sensor.PANICO -> state
        }
        if (!active) return
        if (sensor == Sensor.PANICO) {
            trigger("Botón de pánico")
        } else if (state.mode == AlarmMode.ARMADO) {
            trigger("Sensor ${sensor.name}")
        } else {
            onEvent("SENSOR", "Sensor ${sensor.name} activo (${state.mode.name.lowercase()})")
        }
    }

    /** Llamar seguido (por ejemplo cada 250 ms) para terminar el margen de salida. */
    @Synchronized
    fun tick(): Boolean {
        if (state.mode != AlarmMode.SALIENDO) return false
        val left = secondsLeft()
        if (clock() >= exitUntil) {
            state = state.copy(mode = AlarmMode.ARMADO, exitSecondsLeft = 0)
            onEvent("ARMADO", "Sistema armado")
            return true
        }
        if (left != state.exitSecondsLeft) {
            state = state.copy(exitSecondsLeft = left)
            return true
        }
        return false
    }

    private fun trigger(cause: String) {
        if (state.mode == AlarmMode.ALARMA) return
        state = state.copy(mode = AlarmMode.ALARMA, exitSecondsLeft = 0, alarmCause = cause)
        onEvent("ALARMA", "¡Intruso! $cause")
    }

    private fun secondsLeft(): Int = (((exitUntil - clock()).coerceAtLeast(0) + 999) / 1000).toInt()
}
