package com.cmolnar65.swimlog.sync

import android.content.Context
import org.json.JSONObject

/** Durable per-account/per-workout outcomes for Health Connect export and optional-data recovery. */
internal object HealthConnectExportStateStore {
    private const val PREFS = "health_connect_export_status"
    private const val PREFIX = "workout:"
    const val EXPORTED = "exported"
    const val WAITING_PERMISSION = "waiting_permission"
    const val SWIMLOG_PERMISSION_REQUIRED = "swimlog_permission_required"
    const val NOT_AVAILABLE = "not_available"
    const val DUPLICATE = "skipped_duplicate"
    const val HEALTH_CONNECT_SOURCE = "skipped_health_connect_source"
    const val RETRYING = "retrying"
    const val FAILED = "failed"
    const val CHECKING = "checking"

    data class Status(
        val workoutId: Long,
        val accountKey: String,
        val label: String,
        val updatedAt: Long,
        val workout: String,
        val heartRate: String,
        val calories: String,
        val route: String,
    ) {
        val hasPendingOptional: Boolean
            get() = workout in pendingStates || heartRate in pendingStates || calories in pendingStates || route in pendingStates

        companion object {
            val pendingStates = setOf(WAITING_PERMISSION, SWIMLOG_PERMISSION_REQUIRED, RETRYING, CHECKING)
        }
    }

    @Synchronized
    fun save(context: Context, status: Status) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = key(status.accountKey, status.workoutId)
        prefs.edit().putString(key, JSONObject().apply {
            put("account_key", status.accountKey)
            put("workout_id", status.workoutId)
            put("label", status.label)
            put("updated_at", status.updatedAt)
            put("workout", status.workout)
            put("heart_rate", status.heartRate)
            put("calories", status.calories)
            put("route", status.route)
        }.toString()).apply()
        prune(prefs)
    }

    @Synchronized
    fun get(context: Context, accountKey: String, workoutId: Long): Status? =
        read(context).firstOrNull { it.accountKey == accountKey && it.workoutId == workoutId }

    @Synchronized
    fun forAccount(context: Context, accountKey: String): List<Status> =
        read(context).filter { it.accountKey == accountKey }.sortedByDescending { it.updatedAt }

    @Synchronized
    fun pendingIds(context: Context, accountKey: String, granted: Set<String>, locationReadAllowed: Boolean): List<Long> =
        forAccount(context, accountKey).filter { status ->
            status.workout in setOf(RETRYING, CHECKING) || status.heartRate in setOf(RETRYING, CHECKING) ||
                (status.heartRate == WAITING_PERMISSION && HealthConnectExportPermissions.WRITE_HEART_RATE in granted) ||
                status.calories in setOf(RETRYING, CHECKING) ||
                (status.calories == WAITING_PERMISSION && HealthConnectExportPermissions.WRITE_TOTAL_CALORIES in granted) ||
                status.route in setOf(RETRYING, CHECKING) ||
                (status.route == WAITING_PERMISSION && HealthConnectExportPermissions.WRITE_EXERCISE_ROUTE in granted) ||
                (status.route == SWIMLOG_PERMISSION_REQUIRED && locationReadAllowed)
        }.map { it.workoutId }

    @Synchronized
    fun clearAccount(context: Context, accountKey: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        prefs.all.keys.filter { key ->
            key.startsWith(PREFIX) && runCatching { JSONObject(prefs.getString(key, "") ?: "").optString("account_key") == accountKey }.getOrDefault(false)
        }.forEach { key -> editor.remove(key) }
        editor.apply()
    }

    private fun read(context: Context): List<Status> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
        .asSequence()
        .filter { it.key.startsWith(PREFIX) }
        .mapNotNull { (_, raw) ->
            runCatching {
                val json = JSONObject(raw as String)
                Status(
                    workoutId = json.getLong("workout_id"),
                    accountKey = json.getString("account_key"),
                    label = json.optString("label", "Workout"),
                    updatedAt = json.optLong("updated_at"),
                    workout = json.optString("workout", NOT_AVAILABLE),
                    heartRate = json.optString("heart_rate", NOT_AVAILABLE),
                    calories = json.optString("calories", NOT_AVAILABLE),
                    route = json.optString("route", NOT_AVAILABLE),
                )
            }.getOrNull()
        }.toList()

    private fun prune(prefs: android.content.SharedPreferences) {
        val entries = prefs.all.keys.filter { it.startsWith(PREFIX) }
        if (entries.size <= MAX_ITEMS) return
        val ordered = entries.mapNotNull { key ->
            val time = runCatching { JSONObject(prefs.getString(key, "") ?: "").optLong("updated_at") }.getOrNull()
            time?.let { key to it }
        }.sortedByDescending { it.second }
        prefs.edit().apply { ordered.drop(MAX_ITEMS).forEach { remove(it.first) } }.apply()
    }

    private fun key(accountKey: String, workoutId: Long): String {
        val accountHash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(accountKey.toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "$PREFIX$accountHash:$workoutId"
    }
    private const val MAX_ITEMS = 1000
}
