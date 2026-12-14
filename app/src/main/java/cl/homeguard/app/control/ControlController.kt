package cl.homeguard.app.control

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import cl.homeguard.app.HomeGuardApp
import cl.homeguard.app.MainActivity
import cl.homeguard.app.R
import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.central.HomeState
import cl.homeguard.app.data.Event
import cl.homeguard.app.net.ControlClient
import cl.homeguard.app.net.DeviceConfig
import cl.homeguard.app.net.Telemetry
import cl.homeguard.app.net.Discovery
import cl.homeguard.app.net.FoundCentral
import cl.homeguard.app.net.Protocol
import cl.homeguard.app.security.SessionUser
import cl.homeguard.app.security.TlsConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class Link { DESCONECTADO, CONECTANDO, CONECTADO }

data class ControlState(
    val link: Link = Link.DESCONECTADO,
    val centralName: String? = null,
    val home: HomeState? = null,
    val lastUpdate: Long = 0,
    val message: String? = null,
    /** Solo con el Arduino Uno (puente Python). */
    val telemetry: Telemetry? = null,
    val config: DeviceConfig? = null,
)

/** Modo CONTROL: este teléfono monitorea y controla una central remota por Wi-Fi + TLS. */
class ControlController(private val app: HomeGuardApp) {
    private val _state = MutableStateFlow(ControlState())
    val state: StateFlow<ControlState> = _state
    private val _found = MutableStateFlow<List<FoundCentral>>(emptyList())
    val found: StateFlow<List<FoundCentral>> = _found
    private val discovery by lazy { Discovery(app) }
    private var client: ControlClient? = null

    fun search() {
        _found.value = emptyList()
        discovery.search { c -> _found.value = (_found.value.filter { it.host != c.host } + c) }
    }

    fun stopSearch() = discovery.stopSearch()

    fun connect(host: String, port: Int, code: String, user: SessionUser) {
        disconnect()
        _state.value = ControlState(link = Link.CONECTANDO)
        val c = ControlClient(TlsConfig.clientContext(app), ::onMessage) { reason ->
            _state.value = _state.value.copy(link = Link.DESCONECTADO, message = reason)
            log("CONEXION", "Desconectado: $reason", user.username)
        }
        client = c
        c.connect(host.trim(), port, Protocol.hello(code.trim(), user.username, user.role.name))
    }

    fun disconnect() {
        client?.close()
        client = null
        _state.value = _state.value.copy(link = Link.DESCONECTADO)
    }

    fun command(cmd: String) {
        client?.send(Protocol.cmd(cmd))
    }

    /** Cambia un parámetro del Arduino. El puente y el Arduino validan el rango otra vez. */
    fun setConfig(key: String, value: String) {
        client?.send(Protocol.config(key, value))
    }

    fun clearMessage() { _state.value = _state.value.copy(message = null) }

    private fun onMessage(m: JSONObject) {
        val now = System.currentTimeMillis()
        when (m.optString("t")) {
            "welcome" -> {
                _state.value = _state.value.copy(link = Link.CONECTADO, centralName = m.optString("central"), message = null)
                log("CONEXION", "Conectado a ${m.optString("central")}", null)
            }
            "denied" -> _state.value = _state.value.copy(message = m.optString("reason"))
            "state" -> {
                val home = Protocol.parseState(m)
                val before = _state.value.home
                _state.value = _state.value.copy(home = home, lastUpdate = now, telemetry = Protocol.parseTelemetry(m))
                if (home.mode == AlarmMode.ALARMA && before?.mode != AlarmMode.ALARMA) notifyAlarm(home.alarmCause ?: "Intrusión")
            }
            "config" -> {
                val cfg = Protocol.parseConfig(m)
                if (_state.value.config != null && _state.value.config != cfg) _state.value = _state.value.copy(message = "Configuración aplicada en el Arduino")
                _state.value = _state.value.copy(config = cfg)
            }
            "event" -> log(m.optString("type"), m.optString("detail"), null, m.optLong("ts", now))
            "error" -> _state.value = _state.value.copy(message = m.optString("reason"))
        }
    }

    private fun log(type: String, detail: String, user: String?, ts: Long = System.currentTimeMillis()) {
        val source = _state.value.centralName ?: "CONTROL"
        app.scope.launch { app.db.events().insert(Event(ts = ts, type = type, detail = detail, source = source, user = user)) }
    }

    private fun notifyAlarm(cause: String) {
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return
        val intent = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(app, HomeGuardApp.CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("¡Alarma en ${_state.value.centralName ?: "la casa"}!")
            .setContentText(cause)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(1, n) }
    }
}
