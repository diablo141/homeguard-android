package cl.homeguard.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
    @Query("SELECT * FROM users WHERE username = :username LIMIT 1")
    suspend fun find(username: String): User?

    @Query("SELECT COUNT(*) FROM users")
    suspend fun count(): Int

    @Query("SELECT * FROM users ORDER BY username")
    fun all(): Flow<List<User>>

    @Insert
    suspend fun insert(user: User): Long

    @Update
    suspend fun update(user: User)

    @Query("DELETE FROM users WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface EventDao {
    @Insert
    suspend fun insert(event: Event): Long

    /** type vacío = todos los tipos. */
    @Query(
        "SELECT * FROM events WHERE (:type = '' OR type = :type) AND ts >= :from " +
            "ORDER BY ts DESC LIMIT 500"
    )
    fun query(type: String, from: Long): Flow<List<Event>>

    @Query("SELECT type, COUNT(*) AS total FROM events WHERE ts >= :from GROUP BY type ORDER BY total DESC")
    fun countByType(from: Long): Flow<List<TypeCount>>

    @Query("DELETE FROM events")
    suspend fun clear()
}

data class TypeCount(val type: String, val total: Int)
