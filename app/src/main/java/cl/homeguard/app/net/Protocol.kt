package cl.homeguard.app.net

import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.central.HomeState
import org.json.JSONObject

/**
 * Protocolo entre teléfonos: una línea JSON por mensaje, dentro de un socket TLS 1.2/1.3.
 *
 * Control -> Central
 *   {"t":"hello","code":"483920","user":"pablo","role":"ADMIN"}   primer mensaje, con el código de vinculación
 *   {"t":"cmd","cmd":"ARM"|"DISARM"|"DOOR"}                       solo se aceptan de usuarios ADMIN
 *   {"t":"ping"}
 * Central -> Control
 *   {"t":"welcome","central":"Casa de Pablo"}  o  {"t":"denied","reason":"..."}
 *   {"t":"state","mode":"ARMADO","door":false,"ir":false,"pir":false,"exit":0,"cause":null,"ts":...}
 *   {"t":"event","type":"ALARMA","detail":"...","ts":...}
 *   {"t":"error","reason":"..."}
 *
 * Evaluación 4: cuando la central es el puente Python con el Arduino Uno (iot/puente), además:
 * Control -> Central
 *   {"t":"config","key":"margen","value":"15"}                    cambia un parámetro del Arduino (solo ADMIN)
 * Central -> Control
 *   "state" trae también "uno" (Arduino conectado), "det", "pirwarm", "siren", "up" y "ts" = hora del dato
 *   {"t":"config","margen":8,"sirena":30,"ir":1,"pir":1,"envio":2}   parámetros vigentes en el Arduino
 */
object Protocol {
    const val SERVICE_TYPE = "_homeguard._tcp."
    const val PORT = 8443
    const val MAX_LINE = 4096

    fun hello(code: String, user: String, role: String) =
        JSONObject().put("t", "hello").put("code", code).put("user", user).put("role", role)

    fun cmd(cmd: String) = JSONObject().put("t", "cmd").put("cmd", cmd)
    fun ping() = JSONObject().put("t", "ping")
    fun config(key: String, value: String) = JSONObject().put("t", "config").put("key", key).put("value", value)

    /** Datos extra del Arduino Uno (solo los manda el puente); null si la central es un teléfono. */
    fun parseTelemetry(o: JSONObject): Telemetry? {
        if (!o.has("uno")) return null
        return Telemetry(
            unoConnected = o.optBoolean("uno"),
            detections = o.optInt("det"),
            pirWarmup = o.optInt("pirwarm"),
            siren = o.optBoolean("siren"),
            uptimeSeconds = o.optInt("up"),
            dataTs = o.optLong("ts"),
        )
    }

    fun parseConfig(o: JSONObject) = DeviceConfig(
        exitDelay = o.optInt("margen", 8),
        sirenSeconds = o.optInt("sirena", 30),
        useIr = o.optInt("ir", 1) == 1,
        usePir = o.optInt("pir", 1) == 1,
        sendInterval = o.optInt("envio", 2),
    )
    fun welcome(name: String) = JSONObject().put("t", "welcome").put("central", name)
    fun denied(reason: String) = JSONObject().put("t", "denied").put("reason", reason)
    fun error(reason: String) = JSONObject().put("t", "error").put("reason", reason)

    fun event(type: String, detail: String, ts: Long) =
        JSONObject().put("t", "event").put("type", type).put("detail", detail).put("ts", ts)

    fun state(s: HomeState, ts: Long): JSONObject = JSONObject()
        .put("t", "state")
        .put("mode", s.mode.name)
        .put("door", s.doorOpen)
        .put("ir", s.ir)
        .put("pir", s.pir)
        .put("exit", s.exitSecondsLeft)
        .put("cause", s.alarmCause ?: JSONObject.NULL)
        .put("ts", ts)

    fun parseState(o: JSONObject) = HomeState(
        mode = runCatching { AlarmMode.valueOf(o.getString("mode")) }.getOrDefault(AlarmMode.DESARMADO),
        doorOpen = o.optBoolean("door"),
        ir = o.optBoolean("ir"),
        pir = o.optBoolean("pir"),
        exitSecondsLeft = o.optInt("exit"),
        alarmCause = if (o.isNull("cause")) null else o.optString("cause"),
    )

    /** Lee un mensaje; devuelve null si la línea no es JSON válido o no tiene tipo. */
    fun parse(line: String): JSONObject? {
        if (line.length > MAX_LINE) return null
        return runCatching { JSONObject(line) }.getOrNull()?.takeIf { it.has("t") }
    }
}

/** Datos que manda el Arduino Uno además del estado. dataTs = hora en que el puente recibió el dato. */
data class Telemetry(
    val unoConnected: Boolean,
    val detections: Int,
    val pirWarmup: Int,
    val siren: Boolean,
    val uptimeSeconds: Int,
    val dataTs: Long,
)

/** Parámetros configurables del Arduino (se guardan en su EEPROM). */
data class DeviceConfig(
    val exitDelay: Int,     // margen de salida, s (3..60)
    val sirenSeconds: Int,  // duración de la sirena, s (0 = hasta desarmar, máx. 300)
    val useIr: Boolean,
    val usePir: Boolean,
    val sendInterval: Int,  // intervalo de envío de datos, s (1..30)
)
