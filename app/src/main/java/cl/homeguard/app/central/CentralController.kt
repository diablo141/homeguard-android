package cl.homeguard.app.central

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import cl.homeguard.app.HomeGuardApp
import cl.homeguard.app.data.Event
import cl.homeguard.app.net.CentralServer
import cl.homeguard.app.net.Discovery
import cl.homeguard.app.net.Protocol
import cl.homeguard.app.net.RemoteClient
import cl.homeguard.app.security.TlsConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.SecureRandom

/**
 * Modo CENTRAL: este teléfono hace de dispositivo IoT de la casa (como el Arduino Uno).
 * Mantiene la máquina de estados, lee los sensores, hace sonar la alarma, guarda todo en SQLite y
 * atiende a los teléfonos de control por TLS.
 */
class CentralController(private val app: HomeGuardApp) {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state
    private val _clients = MutableStateFlow<List<RemoteClient>>(emptyList())
    val clients: StateFlow<List<RemoteClient>> = _clients
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running
    private val _pairingCode = MutableStateFlow(newCode())
    val pairingCode: StateFlow<String> = _pairingCode
    private val _useSensors = MutableStateFlow(false)
    val useSensors: StateFlow<Boolean> = _useSensors

    /** Usuario que inició la central (para el historial). */
    var operator: String = "central"
    val name get() = "HomeGuard de $operator"

    private val engine = AlarmEngine(onEvent = ::onEngineEvent)
    private var server: CentralServer? = null
    private val discovery by lazy { Discovery(app) }
    private val sensors by lazy { PhoneSensors(app) { s, active -> engine.sensor(s, active); publish() } }
    private var ticker: Job? = null
    private var tone: ToneGenerator? = null

    val hasPhoneSensors get() = sensors.hasProximity || sensors.hasAccelerometer
    val fingerprint by lazy { TlsConfig.shortFingerprint(app) }

    fun start(user: String) {
        if (_running.value) return
        operator = user
        val srv = CentralServer(
            ssl = TlsConfig.serverContext(app),
            pairingCode = { _pairingCode.value },
            centralName = name,
            onCommand = ::remoteCommand,
            stateSnapshot = { Protocol.state(engine.state, System.currentTimeMillis()) },
            onClientsChanged = { list ->
                val before = _clients.value
                _clients.value = list
                list.filter { c -> before.none { it.address == c.address && it.user == c.user } }
                    .forEach { log("CONEXION", "Control conectado: ${it.user} (${it.role}) desde ${it.address}", it.user) }
            },
        )
        app.scope.launch {
            runCatching { srv.start() }.onFailure {
                log("ERROR", "No se pudo abrir el puerto ${Protocol.PORT}: ${it.message}", null)
                return@launch
            }
            server = srv
            discovery.advertise(name, Protocol.PORT)
            _running.value = true
            log("CENTRAL", "Central iniciada por $user", user)
        }
        ticker = app.scope.launch {
            var beat = 0
            while (isActive) {
                delay(250)
                if (engine.tick()) publish()
                if (++beat % 20 == 0) server?.broadcast(Protocol.state(engine.state, System.currentTimeMillis()))
            }
        }
        if (_useSensors.value) sensors.start()
    }

    fun stop() {
        ticker?.cancel()
        sensors.stop()
        discovery.stopAdvertise()
        server?.stop()
        server = null
        stopSiren()
        if (_running.value) log("CENTRAL", "Central detenida", operator)
        _running.value = false
    }

    fun setUseSensors(on: Boolean) {
        _useSensors.value = on
        if (!_running.value) return
        if (on) sensors.start() else sensors.stop()
    }

    fun regenerateCode() {
        _pairingCode.value = newCode()
        log("SEGURIDAD", "Código de vinculación cambiado", operator)
    }

    // Acciones locales (pantalla de la central). El PIN local lo revisa la pantalla con la contraseña del usuario.
    fun arm(by: String) { engine.arm(by); publish() }
    fun disarm(by: String) { engine.disarm(by); publish() }
    fun toggleDoor(by: String) { engine.toggleDoor(by); publish() }
    fun simulate(sensor: Sensor, active: Boolean) { engine.sensor(sensor, active); publish() }

    private fun remoteCommand(cmd: String, client: RemoteClient): String? {
        val by = "${client.user} (remoto)"
        val ok = when (cmd) {
            "ARM" -> engine.arm(by).also { if (!it) return "La alarma ya está armada" }
            "DISARM" -> engine.disarm(by).also { if (!it) return "La alarma ya está desarmada" }
            "DOOR" -> { engine.toggleDoor(by); true }
            else -> return "Comando desconocido"
        }
        if (ok) publish()
        return null
    }

    private fun publish() {
        val s = engine.state
        val old = _state.value
        _state.value = s
        server?.broadcast(Protocol.state(s, System.currentTimeMillis()))
        if (s.mode == AlarmMode.ALARMA && old.mode != AlarmMode.ALARMA) startSiren()
        if (s.mode != AlarmMode.ALARMA && old.mode == AlarmMode.ALARMA) stopSiren()
    }

    private fun onEngineEvent(type: String, detail: String) {
        val ts = System.currentTimeMillis()
        server?.broadcast(Protocol.event(type, detail, ts))
        log(type, detail, null, ts)
    }

    private fun log(type: String, detail: String, user: String?, ts: Long = System.currentTimeMillis()) {
        app.scope.launch { app.db.events().insert(Event(ts = ts, type = type, detail = detail, source = "CENTRAL", user = user ?: operator)) }
    }

    private fun startSiren() {
        runCatching {
            tone = ToneGenerator(AudioManager.STREAM_ALARM, 100).also { it.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK) }
        }
        vibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 300), 0))
    }

    private fun stopSiren() {
        tone?.let { runCatching { it.stopTone(); it.release() } }
        tone = null
        vibrator()?.cancel()
    }

    @Suppress("DEPRECATION")
    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator

    companion object {
        private val random = SecureRandom()
        private fun newCode() = "%06d".format(random.nextInt(1_000_000))
    }
}
