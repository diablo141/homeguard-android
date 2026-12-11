package cl.homeguard.app.net

import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * Cliente TLS del teléfono de control. Se conecta a la central, se identifica con el código de vinculación y
 * recibe estado y eventos. Envía un ping cada 10 s para detectar cortes.
 */
class ControlClient(
    private val ssl: SSLContext,
    private val onMessage: (JSONObject) -> Unit,
    private val onClosed: (reason: String) -> Unit,
) {
    @Volatile private var socket: SSLSocket? = null
    private var writer: BufferedWriter? = null

    fun connect(host: String, port: Int, hello: JSONObject) {
        thread(name = "control-client", isDaemon = true) {
            var reason = "Conexión cerrada"
            try {
                val s = ssl.socketFactory.createSocket() as SSLSocket
                socket = s
                s.connect(InetSocketAddress(host, port), 5_000)
                s.enabledProtocols = s.supportedProtocols.filter { it in TlsSecurity.ALLOWED }.toTypedArray()
                s.soTimeout = 30_000
                s.startHandshake()
                writer = BufferedWriter(OutputStreamWriter(s.outputStream, Charsets.UTF_8))
                send(hello)
                startPing(s)
                val reader = BufferedReader(InputStreamReader(s.inputStream, Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    val msg = Protocol.parse(line) ?: continue
                    if (msg.optString("t") == "denied") reason = msg.optString("reason", "Rechazado")
                    onMessage(msg)
                }
            } catch (e: javax.net.ssl.SSLException) {
                reason = "Conexión segura rechazada: ${e.message}"
            } catch (e: Exception) {
                if (socket != null) reason = "No se pudo conectar: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                val wasOpen = socket != null
                close()
                if (wasOpen) onClosed(reason)
            }
        }
    }

    private fun startPing(s: SSLSocket) = thread(name = "control-ping", isDaemon = true) {
        while (!s.isClosed) {
            Thread.sleep(10_000)
            if (!s.isClosed) send(Protocol.ping())
        }
    }

    fun send(o: JSONObject) {
        val w = writer ?: return
        thread(isDaemon = true) {
            try {
                synchronized(w) { w.write(o.toString()); w.write("\n"); w.flush() }
            } catch (_: Exception) {
                close()
            }
        }
    }

    fun close() {
        val s = socket
        socket = null
        writer = null
        runCatching { s?.close() }
    }
}
