package cl.homeguard.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import cl.homeguard.app.central.CentralController
import cl.homeguard.app.control.ControlController
import cl.homeguard.app.data.AppDatabase
import cl.homeguard.app.security.AuthRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Punto de entrada: crea la base de datos y los controladores una sola vez para toda la app. */
class HomeGuardApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var db: AppDatabase
        private set
    lateinit var auth: AuthRepository
        private set
    val central by lazy { CentralController(this) }
    val control by lazy { ControlController(this) }

    override fun onCreate() {
        super.onCreate()
        db = AppDatabase.create(this)
        auth = AuthRepository(db.users())
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARM, "Alarmas", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avisos de intrusión de la central HomeGuard"
            }
        )
    }

    companion object {
        const val CHANNEL_ALARM = "alarmas"
    }
}
