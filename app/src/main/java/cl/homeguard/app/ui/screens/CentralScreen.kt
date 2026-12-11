package cl.homeguard.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.homeguard.app.HomeGuardApp
import cl.homeguard.app.MainActivity
import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.central.Sensor
import cl.homeguard.app.data.Role
import cl.homeguard.app.net.Discovery
import cl.homeguard.app.net.Emulator
import cl.homeguard.app.net.Protocol
import cl.homeguard.app.security.SessionUser
import cl.homeguard.app.ui.StatusCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Pantalla del teléfono CENTRAL: estado, código de vinculación, controles conectados y simulador de sensores. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CentralScreen(app: HomeGuardApp, user: SessionUser, onHistory: () -> Unit, onBack: () -> Unit) {
    val c = app.central
    val state by c.state.collectAsStateWithLifecycle()
    val running by c.running.collectAsStateWithLifecycle()
    val code by c.pairingCode.collectAsStateWithLifecycle()
    val clients by c.clients.collectAsStateWithLifecycle()
    val useSensors by c.useSensors.collectAsStateWithLifecycle()
    val activity = LocalContext.current as? MainActivity
    val scope = rememberCoroutineScope()
    val admin = user.role == Role.ADMIN
    val me = user.username

    LaunchedEffect(Unit) { c.start(me) }
    DisposableEffect(Unit) {
        activity?.keepScreenOn(true)
        onDispose { activity?.keepScreenOn(false) }
    }
    val leave = { c.stop(); onBack() }
    BackHandler(onBack = leave)

    fun pulse(sensor: Sensor) = scope.launch {
        c.simulate(sensor, true); delay(1_000); c.simulate(sensor, false)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Central de la casa") },
            navigationIcon = { IconButton(leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Detener y volver") } },
            actions = { IconButton(onHistory) { Icon(Icons.Filled.History, "Historial") } },
        )
    }) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusCard(state)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (running) "Esperando controles (TLS, puerto ${Protocol.PORT})" else "Iniciando…", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(code.chunked(3).joinToString(" "), fontSize = 34.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        if (admin) IconButton({ c.regenerateCode() }) { Icon(Icons.Filled.Refresh, "Nuevo código") }
                    }
                    Text("Código de vinculación: escríbelo en el teléfono de control.", style = MaterialTheme.typography.bodySmall)
                    Text("IP de este teléfono: " + Discovery.localIps().joinToString(", ").ifEmpty { "sin red" })
                    if (Emulator.isEmulator) {
                        Text(
                            "Emulador: en el PC ejecuta  adb -s emulator-5554 forward tcp:${Protocol.PORT} tcp:${Protocol.PORT}  " +
                                "y en el otro emulador conéctate a ${Emulator.HOST_ALIAS}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    Text("Certificado: ${c.fingerprint}", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text("Controles conectados: ${clients.size}", style = MaterialTheme.typography.titleSmall)
                    clients.forEach { Text("• ${it.user} (${it.role}) — ${it.address}") }
                }
            }

            Text("Controles locales", style = MaterialTheme.typography.titleMedium)
            if (!admin) Text("Tu usuario es INVITADO: solo puede monitorear.", color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ c.arm(me) }, enabled = admin && state.mode == AlarmMode.DESARMADO, modifier = Modifier.weight(1f)) { Text("Armar") }
                Button(
                    { c.disarm(me) }, enabled = admin && state.mode != AlarmMode.DESARMADO, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text("Desarmar") }
            }
            OutlinedButton({ c.toggleDoor(me) }, enabled = admin, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.doorOpen) "Cerrar puerta (servo)" else "Abrir puerta (servo)")
            }

            Text("Sensores", style = MaterialTheme.typography.titleMedium)
            if (c.hasPhoneSensors) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Usar sensores reales del teléfono (proximidad = IR, movimiento = PIR)", Modifier.weight(1f))
                    Switch(useSensors, { c.setUseSensors(it) })
                }
            }
            Text("Simulador (como los sensores del Arduino):", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ pulse(Sensor.IR) }, Modifier.weight(1f)) { Text("Obstáculo IR") }
                OutlinedButton({ pulse(Sensor.PIR) }, Modifier.weight(1f)) { Text("Movimiento PIR") }
            }
            Button(
                { c.simulate(Sensor.PANICO, true) }, Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("Botón de pánico") }
        }
    }
}
