package cl.homeguard.app.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Hash de contraseñas con PBKDF2-HMAC-SHA256 y sal aleatoria de 16 bytes (ISO/IEC 27400: cifrado de credenciales).
 * La contraseña nunca se guarda: solo sal, hash e iteraciones.
 */
object PasswordHasher {
    const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private val random = SecureRandom()

    data class Hashed(val salt: String, val hash: String, val iterations: Int)

    fun hash(password: CharArray, iterations: Int = ITERATIONS): Hashed {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        return Hashed(b64(salt), b64(derive(password, salt, iterations)), iterations)
    }

    fun verify(password: CharArray, salt: String, hash: String, iterations: Int): Boolean {
        val expected = Base64.getDecoder().decode(hash)
        val actual = derive(password, Base64.getDecoder().decode(salt), iterations)
        return MessageDigest.isEqual(expected, actual) // comparación en tiempo constante
    }

    /** Reglas mínimas: 8 caracteres, al menos una letra y un número. Devuelve el motivo o null si es válida. */
    fun weakness(password: String): String? = when {
        password.length < 8 -> "La contraseña debe tener al menos 8 caracteres"
        password.none { it.isLetter() } -> "La contraseña debe tener al menos una letra"
        password.none { it.isDigit() } -> "La contraseña debe tener al menos un número"
        else -> null
    }

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
}
