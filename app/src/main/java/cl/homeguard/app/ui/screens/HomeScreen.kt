package cl.homeguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import cl.homeguard.app.data.Role
import cl.homeguard.app.security.SessionUser

/** Elige el papel de este teléfono: CENTRAL (la casa) o CONTROL (el teléfono del dueño). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    user: SessionUser,
    onCentral: () -> Unit,
    onControl: () -> Unit,
    onHistory: () -> Unit,
    onUsers: () -> Unit,
    onLogout: () -> Unit,
) {
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Hola, ${user.username}") },
            actions = { IconButton(onLogout) { Icon(Icons.AutoMirrored.Filled.Logout, "Cerrar sesión") } },
        )
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Rol: ${user.role.name}", style = MaterialTheme.typography.labelLarge)
            Text("¿Qué hará este teléfono?", style = MaterialTheme.typography.titleMedium)
            Option(Icons.Filled.Home, "Central de la casa", "Este teléfono es el dispositivo IoT: sensores, sirena y estado. Espera a los teléfonos de control.", onCentral)
            Option(Icons.Filled.PhoneAndroid, "Control remoto", "Conéctate a una central por Wi-Fi para ver el estado, recibir alarmas y armar o desarmar.", onControl)
            Option(Icons.Filled.History, "Historial", "Eventos y lecturas guardados en la base de datos del teléfono.", onHistory)
            if (user.role == Role.ADMIN) Option(Icons.Filled.Group, "Usuarios", "Crear cuentas y asignar roles (ADMIN o INVITADO).", onUsers)
        }
    }
}

@Composable
private fun Option(icon: ImageVector, title: String, desc: String, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        ListItem(
            leadingContent = { Icon(icon, null, Modifier.size(36.dp)) },
            headlineContent = { Text(title) },
            supportingContent = { Text(desc) },
        )
    }
}
