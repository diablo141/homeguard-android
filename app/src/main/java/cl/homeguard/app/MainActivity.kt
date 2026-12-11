package cl.homeguard.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import cl.homeguard.app.ui.screens.CentralScreen
import cl.homeguard.app.ui.screens.ControlScreen
import cl.homeguard.app.ui.screens.HistoryScreen
import cl.homeguard.app.ui.screens.HomeScreen
import cl.homeguard.app.ui.screens.LoginScreen
import cl.homeguard.app.ui.screens.UsersScreen
import cl.homeguard.app.ui.theme.HomeGuardTheme

class MainActivity : ComponentActivity() {
    private val app get() = application as HomeGuardApp
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Seguridad: no permitir capturas de pantalla ni vista previa en "recientes" (datos de la casa y códigos).
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            HomeGuardTheme {
                val nav = rememberNavController()
                val session by app.auth.session.collectAsStateWithLifecycle()

                // Si la sesión se cierra (salir o inactividad), volver al login.
                LaunchedEffect(session) {
                    val route = nav.currentBackStackEntry?.destination?.route
                    if (session == null && route != null && route != "login") {
                        app.central.stop()
                        app.control.disconnect()
                        nav.navigate("login") { popUpTo(0) }
                    }
                }

                NavHost(nav, startDestination = "login") {
                    composable("login") {
                        LoginScreen(app.auth) { nav.navigate("home") { popUpTo("login") { inclusive = true } } }
                    }
                    composable("home") {
                        val user = session ?: return@composable
                        HomeScreen(
                            user = user,
                            onCentral = { nav.navigate("central") },
                            onControl = { nav.navigate("control") },
                            onHistory = { nav.navigate("history") },
                            onUsers = { nav.navigate("users") },
                            onLogout = { app.auth.logout() },
                        )
                    }
                    composable("central") {
                        val user = session ?: return@composable
                        CentralScreen(app, user, onHistory = { nav.navigate("history") }, onBack = { nav.popBackStack() })
                    }
                    composable("control") {
                        val user = session ?: return@composable
                        ControlScreen(app, user, onHistory = { nav.navigate("history") }, onBack = { nav.popBackStack() })
                    }
                    composable("history") {
                        val user = session ?: return@composable
                        HistoryScreen(app, user, onBack = { nav.popBackStack() })
                    }
                    composable("users") {
                        val user = session ?: return@composable
                        UsersScreen(app, user, onBack = { nav.popBackStack() })
                    }
                }
            }
        }
    }

    /** Cada toque renueva la sesión; si pasaron 5 min sin uso, la sesión se cierra. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        app.auth.touch()
    }

    override fun onResume() {
        super.onResume()
        app.auth.touch()
    }

    /** La central debe quedar con la pantalla encendida mientras atiende a los controles. */
    fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
