package cl.homeguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cl.homeguard.app.central.HomeState
import cl.homeguard.app.net.DeviceConfig
import cl.homeguard.app.net.Telemetry
import cl.homeguard.app.ui.formatTime

/** Datos que llegan del Arduino Uno, con su unidad y la hora del último dato. */
@Composable
fun ArduinoDataCard(t: Telemetry, home: HomeState, now: Long) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Datos del Arduino Uno", style = MaterialTheme.typography.titleMedium)
            if (!t.unoConnected) {
                Text("El Arduino no está conectado al puente (revisa el cable USB).", color = MaterialTheme.colorScheme.error)
            }
            if (t.dataTs > 0) {
                val ago = ((now - t.dataTs) / 1000).coerceAtLeast(0)
                Text("Último dato: ${formatTime(t.dataTs)} (hace $ago s)", fontWeight = FontWeight.SemiBold,
                    color = if (ago > 15) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
            DataRow("Sensor IR de obstáculos (digital)", if (home.ir) "1 = obstáculo" else "0 = libre")
            DataRow("Sensor PIR de movimiento (digital)", if (home.pir) "1 = movimiento" else "0 = quieto")
            if (t.pirWarmup > 0) DataRow("PIR estabilizándose", "${t.pirWarmup} s")
            DataRow("Alarmas disparadas", "${t.detections} eventos")
            DataRow("Sirena (buzzer)", if (t.siren) "Sonando" else "Apagada")
            DataRow("Tiempo encendido", "${t.uptimeSeconds} s")
        }
    }
}

/** Actuador: la cerradura de la puerta movida por el servo SG90. */
@Composable
fun DoorActuatorCard(home: HomeState?, enabled: Boolean, onOpen: () -> Unit, onClose: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Cerradura de la puerta (servo SG90)", style = MaterialTheme.typography.titleMedium)
            val open = home?.doorOpen == true
            Text(
                if (home == null) "Estado: desconocido" else if (open) "Estado: ABIERTA (servo en 0°)" else "Estado: CERRADA (servo en 90°)",
                fontWeight = FontWeight.Bold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onOpen, enabled = enabled && home != null && !open, modifier = Modifier.weight(1f)) { Text("Abrir") }
                Button(onClose, enabled = enabled && home != null && open, modifier = Modifier.weight(1f)) { Text("Cerrar") }
            }
        }
    }
}

/** Configuración remota: cada cambio se envía al Arduino, que lo aplica al instante y lo guarda en su EEPROM. */
@Composable
fun ArduinoConfigCard(cfg: DeviceConfig?, enabled: Boolean, onSet: (key: String, value: String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Configuración del Arduino", style = MaterialTheme.typography.titleMedium)
            if (cfg == null) {
                Text("Esperando la configuración del Arduino…", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            Text("Se guarda en la EEPROM: se conserva aunque se reinicie la placa.", style = MaterialTheme.typography.bodySmall)
            NumberSetting("Margen de salida al armar", "s", 3..60, cfg.exitDelay, enabled) { onSet("margen", it.toString()) }
            NumberSetting("Duración de la sirena (0 = hasta desarmar)", "s", 0..300, cfg.sirenSeconds, enabled) { onSet("sirena", it.toString()) }
            NumberSetting("Intervalo de envío de datos", "s", 1..30, cfg.sendInterval, enabled) { onSet("envio", it.toString()) }
            HorizontalDivider()
            SwitchSetting("Usar sensor IR", cfg.useIr, enabled) { onSet("ir", if (it) "1" else "0") }
            SwitchSetting("Usar sensor PIR", cfg.usePir, enabled) { onSet("pir", if (it) "1" else "0") }
            HorizontalDivider()
            PinSetting(enabled) { onSet("clave", it) }
        }
    }
}

@Composable
private fun DataRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun NumberSetting(label: String, unit: String, range: IntRange, current: Int, enabled: Boolean, onApply: (Int) -> Unit) {
    var text by remember(current) { mutableStateOf(current.toString()) }
    val value = text.toIntOrNull()
    val valid = value != null && value in range
    Column {
        Text("$label: $current $unit", style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                text, { v -> text = v.filter { it.isDigit() }.take(3) },
                label = { Text("${range.first}–${range.last} $unit") }, singleLine = true, isError = !valid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
            )
            Button({ onApply(value!!) }, enabled = enabled && valid && value != current) { Text("Aplicar") }
        }
    }
}

@Composable
private fun SwitchSetting(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

@Composable
private fun PinSetting(enabled: Boolean, onApply: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            pin, { v -> pin = v.filter { it.isDigit() }.take(4) },
            label = { Text("Nueva clave del teclado (4 dígitos)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.weight(1f),
        )
        Button({ onApply(pin); pin = "" }, enabled = enabled && pin.length == 4) { Text("Cambiar") }
    }
}
