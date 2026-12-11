package cl.homeguard.app.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.homeguard.app.HomeGuardApp
import cl.homeguard.app.data.Role
import cl.homeguard.app.security.SessionUser
import cl.homeguard.app.ui.formatTime
import cl.homeguard.app.ui.theme.Rojo
import kotlinx.coroutines.launch

private val TYPES = listOf("" to "Todos", "ALARMA" to "Alarmas", "ARMADO" to "Armado", "DESARMADO" to "Desarmado",
    "SENSOR" to "Sensores", "PUERTA" to "Puerta", "CONEXION" to "Conexiones", "SEGURIDAD" to "Seguridad")
private val RANGES = listOf(3_600_000L to "1 h", 86_400_000L to "24 h", 7 * 86_400_000L to "7 días", 0L to "Todo")

/** Consulta de los datos guardados en SQLite, con filtros por tipo y por fecha, y un resumen por tipo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(app: HomeGuardApp, user: SessionUser, onBack: () -> Unit) {
    var type by remember { mutableStateOf("") }
    var range by remember { mutableIntStateOf(1) }
    val from = remember(range) { RANGES[range].first.let { if (it == 0L) 0L else System.currentTimeMillis() - it } }
    val events by remember(type, from) { app.db.events().query(type, from) }.collectAsStateWithLifecycle(emptyList())
    val counts by remember(from) { app.db.events().countByType(from) }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Historial") },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
            actions = {
                if (user.role == Role.ADMIN) IconButton({ scope.launch { app.db.events().clear() } }) {
                    Icon(Icons.Filled.DeleteSweep, "Borrar historial")
                }
            },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TYPES.forEach { (k, label) -> FilterChip(type == k, { type = k }, label = { Text(label) }) }
            }
            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RANGES.forEachIndexed { i, (_, label) -> FilterChip(range == i, { range = i }, label = { Text(label) }) }
            }
            Text(
                counts.joinToString("  ·  ") { "${it.type}: ${it.total}" }.ifEmpty { "Sin eventos en este periodo" },
                Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
            )
            HorizontalDivider()
            LazyColumn {
                items(events, key = { it.id }) { e ->
                    ListItem(
                        overlineContent = { Text("${formatTime(e.ts)} · ${e.source}") },
                        headlineContent = { Text(e.type, color = if (e.type == "ALARMA") Rojo else MaterialTheme.colorScheme.onSurface) },
                        supportingContent = { Text(e.detail + (e.user?.let { " · $it" } ?: "")) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}
