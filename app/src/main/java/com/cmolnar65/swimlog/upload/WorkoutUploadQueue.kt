package com.cmolnar65.swimlog.upload

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.CipherOutputStream
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Persists selected workout files encrypted in app-private storage until the server accepts them. */
internal class WorkoutUploadQueue(context: Context) {
    private val root = File(context.applicationContext.filesDir, "workout_upload_queue")
    private val metadataFile = File(root, "queue-v1.enc")
    private val resolver = context.applicationContext.contentResolver
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun add(uri: Uri, accountKey: String, locationId: Long? = null, locationName: String? = null): QueuedWorkoutFile = mutex.withLock {
        withContext(Dispatchers.IO) {
            val (name, declaredSize) = selectedFileDetails(uri)
            if (!WorkoutFilePolicy.isSupported(name)) throw IllegalArgumentException("Choose a FIT, CSV, GPX, TCX, ZIP, or GZ workout file.")
            if (declaredSize != null && declaredSize > WorkoutFilePolicy.MAX_FILE_BYTES) {
                throw IllegalArgumentException("Workout files may not exceed 10 MB.")
            }
            val source = resolver.openInputStream(uri) ?: throw IllegalArgumentException("The selected file could not be opened.")
            if (!root.exists() && !root.mkdirs()) throw IllegalStateException("The upload queue could not be created.")
            val id = UUID.randomUUID().toString()
            val encryptedFile = dataFile(id)
            val tempFile = File(root, "$id.tmp")
            val key = encryptionKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
            var total = 0L
            try {
                source.use { input ->
                    FileOutputStream(tempFile).use { fileOutput ->
                        fileOutput.write(cipher.iv)
                        CipherOutputStream(fileOutput, cipher).use { encryptedOutput ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > WorkoutFilePolicy.MAX_FILE_BYTES) throw IllegalArgumentException("Workout files may not exceed 10 MB.")
                                encryptedOutput.write(buffer, 0, count)
                            }
                        }
                    }
                }
                if (total <= 0L) throw IllegalArgumentException("The selected file is empty.")
                if (declaredSize != null && declaredSize != total) throw IllegalArgumentException("The selected file could not be read completely.")
                if (!tempFile.renameTo(encryptedFile)) throw IllegalStateException("The selected file could not be saved to the upload queue.")
                val entry = QueuedWorkoutFile(
                    id = id,
                    fileName = name,
                    accountKey = accountKey,
                    addedAtMillis = System.currentTimeMillis(),
                    sizeBytes = total,
                    state = WorkoutUploadState.QUEUED,
                    locationId = locationId,
                    locationName = locationName,
                )
                try {
                    val entries = readEntries().filterNot { it.id == id } + entry
                    writeEntries(entries)
                } catch (failure: Exception) {
                    encryptedFile.delete()
                    throw failure
                }
                entry
            } catch (failure: Exception) {
                tempFile.delete()
                if (failure is IllegalArgumentException || failure is IllegalStateException) throw failure
                throw IllegalStateException("The selected file could not be saved securely.")
            }
        }
    }

    suspend fun entries(): List<QueuedWorkoutFile> = mutex.withLock {
        withContext(Dispatchers.IO) { readEntries().sortedByDescending { it.addedAtMillis } }
    }

    suspend fun nextQueued(accountKey: String): QueuedWorkoutFile? = mutex.withLock {
        withContext(Dispatchers.IO) {
            readEntries().filter { it.accountKey == accountKey && it.state == WorkoutUploadState.QUEUED }
                .minByOrNull { it.addedAtMillis }
        }
    }

    suspend fun recoverInterruptedUploads() = mutex.withLock {
        withContext(Dispatchers.IO) {
            val entries = readEntries()
            val recovered = entries.map { entry ->
                if (entry.state == WorkoutUploadState.UPLOADING && dataFile(entry.id).isFile) {
                    entry.copy(state = WorkoutUploadState.QUEUED, message = null)
                } else entry
            }
            if (recovered != entries) writeEntries(recovered)
        }
    }

    suspend fun openDecrypted(id: String): InputStream = withContext(Dispatchers.IO) {
        val input = FileInputStream(dataFile(id))
        try {
            val iv = ByteArray(12)
            var offset = 0
            while (offset < iv.size) {
                val count = input.read(iv, offset, iv.size - offset)
                if (count < 0) throw IllegalStateException("The queued file is incomplete.")
                offset += count
            }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, iv))
            }
            CipherInputStream(input, cipher)
        } catch (failure: Exception) {
            input.close()
            throw failure
        }
    }

    suspend fun setState(id: String, state: WorkoutUploadState, message: String? = null) = mutex.withLock {
        withContext(Dispatchers.IO) {
            updateEntry(id) { it.copy(state = state, message = message) }
        }
    }

    suspend fun setImportedWorkoutId(id: String, workoutId: Long) = mutex.withLock {
        withContext(Dispatchers.IO) {
            updateEntry(id) { it.copy(importedWorkoutId = workoutId) }
        }
    }

    suspend fun finish(id: String, state: WorkoutUploadState, message: String? = null, reviewImportId: Long? = null) = mutex.withLock {
        withContext(Dispatchers.IO) {
            updateEntry(id) { it.copy(state = state, message = message, reviewImportId = reviewImportId) }
            dataFile(id).delete()
            trimCompletedEntries()
        }
    }

    suspend fun retry(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            updateEntry(id) { current ->
                if (dataFile(id).isFile) current.copy(state = WorkoutUploadState.QUEUED, message = null) else current
            }
        }
    }

    suspend fun remove(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val entries = readEntries().filterNot { it.id == id }
            writeEntries(entries)
            dataFile(id).delete()
        }
    }

    private fun selectedFileDetails(uri: Uri): Pair<String, Long?> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "workout-file"
        var size: Long? = null
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameColumn >= 0) name = cursor.getString(nameColumn) ?: name
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
            }
        }
        return WorkoutFilePolicy.safeDisplayName(name) to size
    }

    private fun updateEntry(id: String, transform: (QueuedWorkoutFile) -> QueuedWorkoutFile) {
        val entries = readEntries()
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0) return
        writeEntries(entries.toMutableList().also { it[index] = transform(it[index]) })
    }

    private fun trimCompletedEntries() {
        val entries = readEntries().sortedByDescending { it.addedAtMillis }
        val completed = entries.filter { it.state in setOf(WorkoutUploadState.IMPORTED, WorkoutUploadState.DUPLICATE, WorkoutUploadState.REVIEW_REQUIRED) }
        val remove = completed.drop(20).map { it.id }.toSet()
        remove.forEach { dataFile(it).delete() }
        if (remove.isNotEmpty()) writeEntries(entries.filterNot { it.id in remove })
    }

    private fun readEntries(): List<QueuedWorkoutFile> {
        if (!metadataFile.isFile) return emptyList()
        val bytes = metadataFile.readBytes()
        if (bytes.size <= 12) throw IllegalStateException("The upload queue could not be read.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        }
        val plaintext = cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        return json.decodeFromString(plaintext)
    }

    private fun writeEntries(entries: List<QueuedWorkoutFile>) {
        if (!root.exists() && !root.mkdirs()) throw IllegalStateException("The upload queue could not be saved.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, encryptionKey()) }
        val ciphertext = cipher.doFinal(json.encodeToString(entries).toByteArray(Charsets.UTF_8))
        val temp = File(root, "queue-v1.tmp")
        FileOutputStream(temp).use { output ->
            output.write(cipher.iv)
            output.write(ciphertext)
            output.fd.sync()
        }
        if (!temp.renameTo(metadataFile)) {
            temp.delete()
            throw IllegalStateException("The upload queue could not be saved.")
        }
    }

    private fun dataFile(id: String) = File(root, "$id.workout.enc")

    private fun encryptionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }

    private companion object {
        const val KEY_ALIAS = "swimlog_workout_upload_key_v1"
    }
}
