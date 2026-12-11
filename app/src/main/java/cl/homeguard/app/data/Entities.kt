package cl.homeguard.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Roles para el control de acceso: ADMIN controla la alarma y los usuarios; INVITADO solo monitorea. */
enum class Role { ADMIN, INVITADO }

@Entity(tableName = "users", indices = [Index(value = ["username"], unique = true)])
data class User(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val username: String,
    val salt: String,
    val hash: String,
    val iterations: Int,
    val role: String,
    val failedAttempts: Int = 0,
    val lockedUntil: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Registro de eventos y lecturas de sensores. source = CENTRAL (local) o el nombre de la central remota. */
@Entity(tableName = "events", indices = [Index("ts"), Index("type")])
data class Event(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val type: String,
    val detail: String,
    val source: String,
    val user: String? = null,
)
