package cl.homeguard.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cl.homeguard.app.security.AuthRepository
import cl.homeguard.app.security.AuthResult
import kotlinx.coroutines.launch

/** Login con usuario y contraseña (SQLite). Si no hay usuarios, la misma pantalla crea el administrador. */
@Composable
fun LoginScreen(auth: AuthRepository, onLoggedIn: () -> Unit) {
    var firstRun by remember { mutableStateOf<Boolean?>(null) }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var pass2 by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { firstRun = !auth.hasUsers() }

    Scaffold { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Filled.Shield, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
            Text("HomeGuard IoT", style = MaterialTheme.typography.headlineMedium)
            val first = firstRun ?: return@Column
            Text(
                if (first) "Primer uso: crea la cuenta de administrador" else "Inicia sesión",
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            )
            OutlinedTextField(user, { user = it; error = null }, label = { Text("Usuario") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                pass, { pass = it; error = null }, label = { Text("Contraseña") }, singleLine = true,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton({ show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Mostrar") }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (first) {
                OutlinedTextField(
                    pass2, { pass2 = it; error = null }, label = { Text("Repite la contraseña") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Mínimo 8 caracteres, con letras y números.", style = MaterialTheme.typography.bodySmall)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            Button(
                enabled = !busy && user.isNotBlank() && pass.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    if (first && pass != pass2) { error = "Las contraseñas no coinciden"; return@Button }
                    busy = true
                    scope.launch {
                        val r = if (first) {
                            when (val reg = auth.register(user, pass)) {
                                is AuthResult.Ok -> auth.login(user, pass)
                                else -> reg
                            }
                        } else auth.login(user, pass)
                        busy = false
                        when (r) {
                            is AuthResult.Ok -> { pass = ""; pass2 = ""; onLoggedIn() }
                            is AuthResult.Error -> error = r.message
                        }
                    }
                },
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(if (first) "Crear administrador" else "Entrar")
            }
        }
    }
}
