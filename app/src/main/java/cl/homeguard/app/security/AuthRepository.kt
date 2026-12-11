package cl.homeguard.app.security

import cl.homeguard.app.data.Role
import cl.homeguard.app.data.User
import cl.homeguard.app.data.UserDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

data class SessionUser(val id: Long, val username: String, val role: Role)

sealed interface AuthResult {
    data class Ok(val user: SessionUser) : AuthResult
    data class Error(val message: String) : AuthResult
}

/**
 * Autenticación local con SQLite. Controles (ISO/IEC 27400):
 * - contraseña con hash PBKDF2 y sal (nunca en texto plano);
 * - bloqueo de 60 s tras 5 intentos fallidos;
 * - el primer usuario registrado es ADMIN; los siguientes los crea un ADMIN (por defecto INVITADO);
 * - la sesión expira tras 5 minutos sin uso.
 */
class AuthRepository(private val users: UserDao, private val clock: () -> Long = System::currentTimeMillis) {
    private val _session = MutableStateFlow<SessionUser?>(null)
    val session: StateFlow<SessionUser?> = _session
    private var lastActivity = 0L

    suspend fun hasUsers(): Boolean = users.count() > 0

    suspend fun register(username: String, password: String, role: Role? = null): AuthResult = withContext(Dispatchers.IO) {
        val name = username.trim().lowercase()
        if (!name.matches(Regex("[a-z0-9._-]{3,20}"))) {
            return@withContext AuthResult.Error("Usuario: 3 a 20 letras, números, punto, guion o guion bajo")
        }
        PasswordHasher.weakness(password)?.let { return@withContext AuthResult.Error(it) }
        if (users.find(name) != null) return@withContext AuthResult.Error("Ese usuario ya existe")
        val first = users.count() == 0
        val current = _session.value
        if (!first && current?.role != Role.ADMIN) {
            return@withContext AuthResult.Error("Solo un administrador puede crear usuarios")
        }
        val finalRole = if (first) Role.ADMIN else role ?: Role.INVITADO
        val h = PasswordHasher.hash(password.toCharArray())
        val id = users.insert(User(username = name, salt = h.salt, hash = h.hash, iterations = h.iterations, role = finalRole.name))
        AuthResult.Ok(SessionUser(id, name, finalRole))
    }

    suspend fun login(username: String, password: String): AuthResult = withContext(Dispatchers.IO) {
        val name = username.trim().lowercase()
        val user = users.find(name) ?: return@withContext AuthResult.Error("Usuario o contraseña incorrectos")
        val now = clock()
        if (user.lockedUntil > now) {
            val s = (user.lockedUntil - now + 999) / 1000
            return@withContext AuthResult.Error("Cuenta bloqueada por intentos fallidos. Espera $s s")
        }
        if (!PasswordHasher.verify(password.toCharArray(), user.salt, user.hash, user.iterations)) {
            val failed = user.failedAttempts + 1
            val locked = failed >= MAX_ATTEMPTS
            users.update(user.copy(failedAttempts = if (locked) 0 else failed, lockedUntil = if (locked) now + LOCK_MS else 0))
            return@withContext AuthResult.Error(
                if (locked) "Demasiados intentos. Cuenta bloqueada 60 s"
                else "Usuario o contraseña incorrectos (${MAX_ATTEMPTS - failed} intentos restantes)"
            )
        }
        if (user.failedAttempts != 0 || user.lockedUntil != 0L) users.update(user.copy(failedAttempts = 0, lockedUntil = 0))
        val s = SessionUser(user.id, user.username, runCatching { Role.valueOf(user.role) }.getOrDefault(Role.INVITADO))
        _session.value = s
        lastActivity = now
        AuthResult.Ok(s)
    }

    /** Llamar en cada interacción. Devuelve false (y cierra la sesión) si pasó el tiempo de inactividad. */
    fun touch(): Boolean {
        if (_session.value == null) return false
        val now = clock()
        if (now - lastActivity > SESSION_MS) {
            logout()
            return false
        }
        lastActivity = now
        return true
    }

    fun logout() {
        _session.value = null
    }

    suspend fun changeRole(user: User, role: Role) = withContext(Dispatchers.IO) {
        requireAdmin()
        users.update(user.copy(role = role.name))
    }

    suspend fun delete(user: User) = withContext(Dispatchers.IO) {
        requireAdmin()
        require(user.id != _session.value?.id) { "No puedes borrarte a ti mismo" }
        users.delete(user.id)
    }

    private fun requireAdmin() {
        check(_session.value?.role == Role.ADMIN) { "Requiere rol ADMIN" }
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        const val LOCK_MS = 60_000L
        const val SESSION_MS = 5 * 60_000L
    }
}
