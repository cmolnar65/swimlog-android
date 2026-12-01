package com.cmolnar65.swimlog.cache

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Entity(tableName = "server_cache")
internal data class EncryptedCacheEntry(
    @PrimaryKey val cacheKey: String,
    val iv: String,
    val ciphertext: String,
    val savedAtMillis: Long,
)

@Dao
internal interface ServerCacheDao {
    @Query("SELECT * FROM server_cache WHERE cacheKey = :key LIMIT 1")
    suspend fun get(key: String): EncryptedCacheEntry?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: EncryptedCacheEntry)

    @Query("DELETE FROM server_cache WHERE cacheKey = :key")
    suspend fun delete(key: String)

    @Query("DELETE FROM server_cache")
    suspend fun deleteAll()

    @Query("DELETE FROM server_cache WHERE cacheKey LIKE :keyPrefix AND cacheKey NOT IN (SELECT cacheKey FROM server_cache WHERE cacheKey LIKE :keyPrefix ORDER BY savedAtMillis DESC LIMIT 8)")
    suspend fun trimCalendarEntries(keyPrefix: String)

    @Query("DELETE FROM server_cache WHERE cacheKey LIKE :keyPrefix AND cacheKey NOT IN (SELECT cacheKey FROM server_cache WHERE cacheKey LIKE :keyPrefix ORDER BY savedAtMillis DESC LIMIT 8)")
    suspend fun trimWorkoutEntries(keyPrefix: String)
}

@Database(entities = [EncryptedCacheEntry::class], version = 1, exportSchema = false)
internal abstract class ServerCacheDatabase : RoomDatabase() {
    abstract fun cacheDao(): ServerCacheDao

    companion object {
        @Volatile private var instance: ServerCacheDatabase? = null

        fun get(context: Context): ServerCacheDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ServerCacheDatabase::class.java,
                "swimlog_server_cache.db",
            ).build().also { instance = it }
        }
    }
}

internal data class CachedPayload(val value: String, val savedAtMillis: Long)

/** Stores only screen fields, encrypting payloads before they enter the app-private Room database. */
internal class LocalServerCache(context: Context) {
    private val dao = ServerCacheDatabase.get(context).cacheDao()
    private val mutex = Mutex()

    suspend fun read(key: String): CachedPayload? = mutex.withLock {
        val entry = dao.get(key) ?: return@withLock null
        val value = runCatching { decrypt(entry.iv, entry.ciphertext) }.getOrNull()
        if (value == null) {
            dao.delete(key)
            null
        } else CachedPayload(value, entry.savedAtMillis)
    }

    suspend fun write(key: String, value: String, savedAtMillis: Long) = mutex.withLock {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        dao.put(
            EncryptedCacheEntry(
                cacheKey = key,
                iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP),
                ciphertext = Base64.encodeToString(encrypted, Base64.NO_WRAP),
                savedAtMillis = savedAtMillis,
            ),
        )
        if (":calendar:" in key) dao.trimCalendarEntries(key.substringBefore(":calendar:") + ":calendar:%")
        if (":workouts:" in key) dao.trimWorkoutEntries(key.substringBefore(":workouts:") + ":workouts:%")
    }

    suspend fun delete(key: String) = mutex.withLock { dao.delete(key) }

    suspend fun clearAll() = mutex.withLock {
        dao.deleteAll()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }

    private fun decrypt(iv: String, ciphertext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            encryptionKey(),
            GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)),
        )
        return String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), Charsets.UTF_8)
    }

    private fun encryptionKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "swimlog_server_cache_key_v1"
    }
}
