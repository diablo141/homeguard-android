package cl.homeguard.app.security

import android.content.Context
import cl.homeguard.app.R
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * TLS entre los teléfonos. La central usa el certificado de res/raw/homeguard_tls.p12 y el control solo acepta
 * ese certificado (certificate pinning por huella SHA-256), así nadie en la red puede hacerse pasar por la central
 * ni leer el tráfico. Encima de TLS, el control debe enviar el código de vinculación que muestra la central.
 *
 * Limitación conocida (prototipo académico): el certificado viene dentro del APK. En producción cada central
 * generaría su propio par de claves en Android Keystore.
 */
object TlsConfig {
    private const val STORE_PASSWORD = "homeguard"
    val PROTOCOLS = arrayOf("TLSv1.3", "TLSv1.2")

    private fun keyStore(context: Context): KeyStore =
        context.resources.openRawResource(R.raw.homeguard_tls).use { input ->
            KeyStore.getInstance("PKCS12").apply { load(input, STORE_PASSWORD.toCharArray()) }
        }

    private fun pinnedFingerprint(context: Context): ByteArray {
        val ks = keyStore(context)
        val cert = ks.getCertificate(ks.aliases().nextElement()) as X509Certificate
        return MessageDigest.getInstance("SHA-256").digest(cert.encoded)
    }

    fun serverContext(context: Context): SSLContext {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(keyStore(context), STORE_PASSWORD.toCharArray())
        return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
    }

    fun clientContext(context: Context): SSLContext {
        val pin = pinnedFingerprint(context)
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                throw CertificateException("No se aceptan clientes")

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("Sin certificado")
                leaf.checkValidity()
                val fp = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                if (!MessageDigest.isEqual(fp, pin)) throw CertificateException("Certificado desconocido: no es una central HomeGuard")
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), null) }
    }

    /** Huella corta para mostrar en pantalla. */
    fun shortFingerprint(context: Context): String =
        pinnedFingerprint(context).take(6).joinToString(":") { "%02X".format(it) }
}
