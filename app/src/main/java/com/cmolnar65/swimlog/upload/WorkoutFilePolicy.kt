package com.cmolnar65.swimlog.upload

internal object WorkoutFilePolicy {
    const val MAX_FILE_BYTES = 10L * 1024L * 1024L
    val extensions = setOf("fit", "csv", "gpx", "tcx", "zip", "gz")

    fun isSupported(fileName: String): Boolean =
        fileName.substringAfterLast('.', "").lowercase() in extensions

    fun pickerMimeTypes(): Array<String> = arrayOf(
        "application/octet-stream",
        "text/csv",
        "application/gpx+xml",
        "application/vnd.ant.fit",
        "application/vnd.garmin.fit",
        "application/vnd.garmin.tcx+xml",
        "application/zip",
        "application/gzip",
    )

    fun safeDisplayName(fileName: String): String {
        val baseName = fileName.substringAfterLast('/').substringAfterLast('\\')
        return baseName.replace(Regex("[\\p{Cntrl}]"), "_").take(160).ifBlank { "workout-file" }
    }

    fun multipartFileName(fileName: String): String = safeDisplayName(fileName)
        .map { if (it.code in 0x20..0x7e && it != '"' && it != '\\') it else '_' }
        .joinToString("")
}

internal enum class WorkoutUploadState {
    QUEUED,
    UPLOADING,
    FAILED,
    IMPORTED,
    DUPLICATE,
    REVIEW_REQUIRED,
}

@kotlinx.serialization.Serializable
internal data class QueuedWorkoutFile(
    val id: String,
    val fileName: String,
    val accountKey: String,
    val addedAtMillis: Long,
    val sizeBytes: Long,
    val state: WorkoutUploadState,
    val message: String? = null,
    val locationId: Long? = null,
    val locationName: String? = null,
    val importedWorkoutId: Long? = null,
    val reviewImportId: Long? = null,
)
