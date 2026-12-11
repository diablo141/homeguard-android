package cl.homeguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cl.homeguard.app.HomeGuardApp
import cl.homeguard.app.data.Event
import cl.homeguard.app.data.Role
import cl.homeguard.app.security.AuthResult
import cl.homeguard.app.security.SessionUser
import kotlinx.coroutines.launch

/** Gestión de usuarios (solo ADMIN): crear cuentas, cambiar rol y borrar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsersScreen(app: HomeGuardApp, user: SessionUser, onBack: () -> Unit) {
    val users by remember { app.db.users().all() }.collectAsStateWithLifecycle(emptyList())
    var name by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(Role.INVITADO) }
    var msg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun audit(detail: String) = scope.launch {
        app.db.events().insert(Event(ts = System.currentTimeMillis(), type = "SEGURIDAD", detail = detail, source = "CONTROL", user = user.username))
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Usuarios") },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
        )
    }) { pad ->
        if (user.role != Role.ADMIN) {
            Text("Solo un administrador puede ver esta pantalla.", Modifier.padding(pad).padding(16.dp))
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Nuevo usuario", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(name, { name = it }, label = { Text("Usuario") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pass, { pass = it }, label = { Text("Contraseña") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Role.entries.forEach { r -> FilterChip(role == r, { role = r }, label = { Text(r.name) }) }
            }
            msg?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
            Button(onClick = {
                scope.launch {
                    when (val r = app.auth.register(name, pass, role)) {
                        is AuthResult.Ok -> { msg = "Usuario ${r.user.username} creado"; audit("Usuario ${r.user.username} creado (${role.name})"); name = ""; pass = "" }
                        is AuthResult.Error -> msg = r.message
                    }
                }
            }, enabled = name.isNotBlank() && pass.isNotEmpty()) { Text("Crear") }
            HorizontalDivider()
            LazyColumn {
                items(users, key = { it.id }) { u ->
                    ListItem(
                        headlineContent = { Text(u.username) },
                        supportingContent = { Text(u.role + if (u.id == user.id) " (tú)" else "") },
                        trailingContent = {
                            if (u.id != user.id) Row {
                                TextButton({
                                    val newRole = if (u.role == Role.ADMIN.name) Role.INVITADO else Role.ADMIN
                                    scope.launch { app.auth.changeRole(u, newRole); audit("Rol de ${u.username} cambiado a ${newRole.name}") }
                                }) { Text(if (u.role == Role.ADMIN.name) "Hacer INVITADO" else "Hacer ADMIN") }
                                IconButton({ scope.launch { app.auth.delete(u); audit("Usuario ${u.username} borrado") } }) {
                                    Icon(Icons.Filled.Delete, "Borrar")
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
