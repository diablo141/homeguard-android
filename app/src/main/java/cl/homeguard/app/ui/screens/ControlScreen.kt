package cl.homeguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.homeguard.app.HomeGuardApp
import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.control.Link
import cl.homeguard.app.data.Role
import cl.homeguard.app.net.Emulator
import cl.homeguard.app.net.Protocol
import cl.homeguard.app.security.SessionUser
import cl.homeguard.app.ui.StatusCard
import cl.homeguard.app.ui.formatTime

/** Pantalla del teléfono de CONTROL: buscar la central, vincularse con el código y monitorear/controlar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlScreen(app: HomeGuardApp, user: SessionUser, onHistory: () -> Unit, onBack: () -> Unit) {
    val ctl = app.control
    val st by ctl.state.collectAsStateWithLifecycle()
    val found by ctl.found.collectAsStateWithLifecycle()
    var host by rememberSaveable { mutableStateOf(if (Emulator.isEmulator) Emulator.HOST_ALIAS else "") }
    var code by remember { mutableStateOf("") }
    val snack = remember { SnackbarHostState() }
    val admin = user.role == Role.ADMIN

    DisposableEffect(Unit) {
        ctl.search()
        onDispose { ctl.stopSearch() }
    }
    // Reloj para mostrar "hace X s" desde el último dato
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(1000) }
    }
    LaunchedEffect(st.message) {
        st.message?.let { snack.showSnackbar(it); ctl.clearMessage() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(st.centralName ?: "Control remoto") },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
                actions = { IconButton(onHistory) { Icon(Icons.Filled.History, "Historial") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (st.link) {
                Link.CONECTANDO -> {
                    Text("Conectando de forma segura (TLS)…")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Link.DESCONECTADO -> {
                    Text("Centrales en esta red Wi-Fi", style = MaterialTheme.typography.titleMedium)
                    if (found.isEmpty()) Text("Buscando… Si no aparece, escribe la IP que muestra la central.", style = MaterialTheme.typography.bodySmall)
                    found.forEach { f ->
                        Card(onClick = { host = f.host }, modifier = Modifier.fillMaxWidth()) {
                            ListItem(headlineContent = { Text(f.name) }, supportingContent = { Text("${f.host}:${f.port}") })
                        }
                    }
                    if (Emulator.isEmulator) {
                        Text(
                            "Emulador: la central de otro emulador se alcanza en ${Emulator.HOST_ALIAS} " +
                                "(antes ejecuta adb forward en el PC, ver README).",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    OutlinedTextField(host, { host = it }, label = { Text("IP de la central") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(code, { v -> code = v.filter { it.isDigit() }.take(6) }, label = { Text("Código de vinculación (6 dígitos)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                    Button(
                        { ctl.connect(host, found.firstOrNull { it.host == host }?.port ?: Protocol.PORT, code, user) },
                        enabled = host.isNotBlank() && code.length == 6, modifier = Modifier.fillMaxWidth(),
                    ) { Text("Conectar") }
                }
                Link.CONECTADO -> {
                    val home = st.home
                    if (home == null) Text("Esperando estado…") else StatusCard(home)
                    if (st.lastUpdate > 0) Text("Última actualización: ${formatTime(st.lastUpdate)}", style = MaterialTheme.typography.bodySmall)
                    if (!admin) Text("Tu usuario es INVITADO: solo puede monitorear.", color = MaterialTheme.colorScheme.error)
                    val mode = home?.mode
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ ctl.command("ARM") }, enabled = admin && mode == AlarmMode.DESARMADO, modifier = Modifier.weight(1f)) { Text("Armar") }
                        Button(
                            { ctl.command("DISARM") }, enabled = admin && mode != null && mode != AlarmMode.DESARMADO, modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) { Text("Desarmar") }
                    }
                    // Actuador: cerradura con servo. Con el Arduino se usan comandos explícitos (abrir / cerrar).
                    val tel = st.telemetry
                    if (tel != null) {
                        DoorActuatorCard(home, admin, onOpen = { ctl.command("DOOR_OPEN") }, onClose = { ctl.command("DOOR_CLOSE") })
                        if (home != null) ArduinoDataCard(tel, home, now)
                        ArduinoConfigCard(st.config, admin && tel.unoConnected) { k, v -> ctl.setConfig(k, v) }
                    } else {
                        OutlinedButton({ ctl.command("DOOR") }, enabled = admin, modifier = Modifier.fillMaxWidth()) {
                            Text(if (home?.doorOpen == true) "Cerrar puerta" else "Abrir puerta")
                        }
                    }
                    OutlinedButton({ ctl.disconnect() }, Modifier.fillMaxWidth()) { Text("Desconectar") }
                }
            }
        }
    }
}
