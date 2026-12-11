package cl.homeguard.app

import cl.homeguard.app.security.PasswordHasher
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordHasherTest {
    @Test fun verificaLaContrasenaCorrecta() {
        val h = PasswordHasher.hash("clave1234".toCharArray(), iterations = 1_000)
        assertTrue(PasswordHasher.verify("clave1234".toCharArray(), h.salt, h.hash, h.iterations))
        assertFalse(PasswordHasher.verify("clave1235".toCharArray(), h.salt, h.hash, h.iterations))
    }

    @Test fun mismaContrasenaDistintoHash() {
        val a = PasswordHasher.hash("clave1234".toCharArray(), iterations = 1_000)
        val b = PasswordHasher.hash("clave1234".toCharArray(), iterations = 1_000)
        assertNotEquals(a.salt, b.salt)
        assertNotEquals(a.hash, b.hash)
    }

    @Test fun reglasDeContrasena() {
        assertNotNull(PasswordHasher.weakness("abc12"))
        assertNotNull(PasswordHasher.weakness("abcdefgh"))
        assertNotNull(PasswordHasher.weakness("12345678"))
        assertNull(PasswordHasher.weakness("homeguard1"))
    }
}
