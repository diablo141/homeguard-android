package cl.homeguard.app.net

import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.SocketException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/** Un teléfono de control conectado y autenticado. */
data class RemoteClient(val user: String, val role: String, val address: String)

/**
 * Servidor TLS de la central. Acepta varios teléfonos de control a la vez.
 * - El primer mensaje debe ser "hello" con el código de vinculación correcto (comparación en tiempo constante).
 * - 3 códigos erróneos desde una misma IP bloquean esa IP por 60 s.
 * - Los comandos solo se aceptan de usuarios con rol ADMIN.
 */
class CentralServer(
    private val ssl: SSLContext,
    private val pairingCode: () -> String,
    private val centralName: String,
    /** Devuelve null si se aceptó, o el motivo del rechazo. */
    private val onCommand: (cmd: String, client: RemoteClient) -> String?,
    private val stateSnapshot: () -> JSONObject,
    private val onClientsChanged: (List<RemoteClient>) -> Unit,
) {
    private var server: SSLServerSocket? = null
    private val sessions = CopyOnWriteArrayList<Session>()
    private val failures = ConcurrentHashMap<String, Pair<Int, Long>>()

    private inner class Session(val socket: SSLSocket, val writer: BufferedWriter) {
        @Volatile var client: RemoteClient? = null
        fun send(o: JSONObject) {
            try {
                synchronized(writer) {
                    writer.write(o.toString()); writer.write("\n"); writer.flush()
                }
            } catch (e: Exception) {
                close()
            }
        }
        fun close() {
            runCatching { socket.close() }
            if (sessions.remove(this)) notifyClients()
        }
    }

    val isRunning get() = server?.isClosed == false

    fun start() {
        if (isRunning) return
        val s = ssl.serverSocketFactory.createServerSocket(Protocol.PORT, 10, InetAddress.getByName("0.0.0.0")) as SSLServerSocket
        s.enabledProtocols = s.supportedProtocols.filter { it in TlsSecurity.ALLOWED }.toTypedArray()
        server = s
        thread(name = "central-accept", isDaemon = true) {
            while (!s.isClosed) {
                try {
                    val socket = s.accept() as SSLSocket
                    thread(name = "central-client", isDaemon = true) { handle(socket) }
                } catch (e: SocketException) {
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "accept", e)
                }
            }
        }
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        sessions.forEach { it.close() }
        sessions.clear()
        notifyClients()
    }

    fun broadcast(o: JSONObject) {
        sessions.filter { it.client != null }.forEach { it.send(o) }
    }

    private fun handle(socket: SSLSocket) {
        val ip = socket.inetAddress.hostAddress ?: "?"
        try {
            socket.soTimeout = 30_000 // si el control no envía nada (ni ping) en 30 s, se corta
            socket.startHandshake()
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            val session = Session(socket, BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8)))
            sessions.add(session)

            val blocked = failures[ip]?.let { (n, until) -> n >= 3 && until > System.currentTimeMillis() } == true
            val hello = reader.readLine()?.let(Protocol::parse)
            if (blocked) {
                session.send(Protocol.denied("Demasiados intentos. Espera 60 s")); session.close(); return
            }
            if (hello == null || hello.optString("t") != "hello" || !codeMatches(hello.optString("code"))) {
                val n = (failures[ip]?.first ?: 0) + 1
                failures[ip] = n to System.currentTimeMillis() + 60_000
                session.send(Protocol.denied("Código de vinculación incorrecto")); session.close(); return
            }
            failures.remove(ip)
            val client = RemoteClient(
                user = hello.optString("user").take(20).ifBlank { "desconocido" },
                role = if (hello.optString("role") == "ADMIN") "ADMIN" else "INVITADO",
                address = ip,
            )
            session.client = client
            session.send(Protocol.welcome(centralName))
            session.send(stateSnapshot())
            notifyClients()

            while (true) {
                val line = reader.readLine() ?: break
                val msg = Protocol.parse(line) ?: continue
                when (msg.optString("t")) {
                    "ping" -> session.send(JSONObject().put("t", "pong"))
                    "cmd" -> {
                        val cmd = msg.optString("cmd")
                        val error = if (client.role != "ADMIN") "Tu usuario es INVITADO: solo puede monitorear"
                        else onCommand(cmd, client)
                        if (error != null) session.send(Protocol.error(error))
                    }
                }
            }
            session.close()
        } catch (e: Exception) {
            Log.i(TAG, "cliente $ip desconectado: ${e.message}")
            sessions.find { it.socket == socket }?.close() ?: runCatching { socket.close() }
        }
    }

    private fun codeMatches(code: String) =
        MessageDigest.isEqual(code.toByteArray(), pairingCode().toByteArray())

    private fun notifyClients() = onClientsChanged(sessions.mapNotNull { it.client })

    companion object { private const val TAG = "CentralServer" }
}

object TlsSecurity {
    val ALLOWED = setOf("TLSv1.3", "TLSv1.2")
}
