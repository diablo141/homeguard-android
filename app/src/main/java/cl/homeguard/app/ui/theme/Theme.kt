package cl.homeguard.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Verde = Color(0xFF2E7D32)
val Rojo = Color(0xFFC62828)
val Ambar = Color(0xFFF9A825)
val Azul = Color(0xFF1565C0)

private val Light = lightColorScheme(primary = Color(0xFF1F4E79), secondary = Color(0xFF00897B), error = Rojo)
private val Dark = darkColorScheme(primary = Color(0xFF9CC7F0), secondary = Color(0xFF80CBC4), error = Color(0xFFEF9A9A))

@Composable
fun HomeGuardTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
