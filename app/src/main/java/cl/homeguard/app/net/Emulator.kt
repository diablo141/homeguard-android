package cl.homeguard.app.net

import android.os.Build

/**
 * Ayuda para la demo con dos emuladores de Android Studio en el mismo PC.
 * Cada emulador tiene su propia red privada (10.0.2.x) y no se ven entre sí. Con
 * `adb -s emulator-5554 forward tcp:8443 tcp:8443` el puerto de la central queda en el PC, y el otro
 * emulador llega al PC con la dirección especial 10.0.2.2.
 */
object Emulator {
    const val HOST_ALIAS = "10.0.2.2"

    val isEmulator: Boolean by lazy {
        Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator") ||
            Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish") ||
            Build.PRODUCT.contains("sdk") || Build.MODEL.contains("Emulator") || Build.MODEL.contains("Android SDK")
    }
}
