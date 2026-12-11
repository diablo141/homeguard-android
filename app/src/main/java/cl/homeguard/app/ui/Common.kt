package cl.homeguard.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cl.homeguard.app.central.AlarmMode
import cl.homeguard.app.central.HomeState
import cl.homeguard.app.ui.theme.Ambar
import cl.homeguard.app.ui.theme.Azul
import cl.homeguard.app.ui.theme.Rojo
import cl.homeguard.app.ui.theme.Verde
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun modeColor(mode: AlarmMode): Color = when (mode) {
    AlarmMode.DESARMADO -> Verde
    AlarmMode.SALIENDO -> Ambar
    AlarmMode.ARMADO -> Azul
    AlarmMode.ALARMA -> Rojo
}

fun modeLabel(s: HomeState): String = when (s.mode) {
    AlarmMode.DESARMADO -> "Desarmado"
    AlarmMode.SALIENDO -> "Saliendo… ${s.exitSecondsLeft} s"
    AlarmMode.ARMADO -> "Armado"
    AlarmMode.ALARMA -> "¡ALARMA!"
}

private val timeFormat = SimpleDateFormat("dd/MM HH:mm:ss", Locale("es", "CL"))
fun formatTime(ts: Long): String = timeFormat.format(Date(ts))

/** Tarjeta grande con el estado de la casa: modo, puerta y sensores (los LED del Arduino). */
@Composable
fun StatusCard(s: HomeState, modifier: Modifier = Modifier) {
    val color = modeColor(s.mode)
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.15f)),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(modeLabel(s), style = MaterialTheme.typography.headlineMedium, color = color, fontWeight = FontWeight.Bold)
            s.alarmCause?.let { Text(it, color = Rojo, fontWeight = FontWeight.SemiBold) }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Indicator("Puerta", if (s.doorOpen) "Abierta" else "Cerrada", s.doorOpen)
                Indicator("IR", if (s.ir) "Obstáculo" else "Libre", s.ir)
                Indicator("PIR", if (s.pir) "Movimiento" else "Quieto", s.pir)
            }
        }
    }
}

@Composable
private fun Indicator(label: String, value: String, active: Boolean) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(10.dp).background(if (active) Rojo else Verde, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
