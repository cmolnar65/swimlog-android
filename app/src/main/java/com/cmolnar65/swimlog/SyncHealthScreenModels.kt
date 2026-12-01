package com.cmolnar65.swimlog

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal enum class SyncProviderStatus(val label: String) {
    DISABLED("Disabled"),
    NEVER_RUN("Not yet recorded"),
    RUNNING("In progress"),
    ATTENTION("Needs attention"),
    STALE("Last success is old"),
    HEALTHY("Last sync succeeded"),
    UNKNOWN("Status unavailable");

    companion object {
        fun fromApi(value: String?): SyncProviderStatus = when (value?.lowercase()) {
            "disabled" -> DISABLED
            "never_run" -> NEVER_RUN
            "running" -> RUNNING
            "attention" -> ATTENTION
            "stale" -> STALE
            "healthy" -> HEALTHY
            else -> UNKNOWN
        }
    }
}

internal data class SyncProviderHealth(
    val name: String,
    val enabled: Boolean,
    val status: SyncProviderStatus,
    val lastAttemptSeconds: Long?,
    val lastSuccessSeconds: Long?,
    val lastCompletedScanSeconds: Long?,
    val lastPartialScanSeconds: Long?,
    val nextScheduledSeconds: Long?,
    val counts: Map<String, Long>,
)

internal data class SyncHealthReport(val providers: List<SyncProviderHealth>)

internal object SyncHealthParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val safeCountKeys = setOf(
        "imported", "already", "pending", "open_water_review", "failed", "added", "updated",
        "skipped", "duplicates", "possible_duplicates", "conflicts", "invalid", "retry",
        "rejected", "workouts", "measurements",
    )

    fun parse(raw: String): SyncHealthReport? {
        val root = runCatching { json.parseToJsonElement(raw).objectOrNull() }.getOrNull() ?: return null
        val envelope = root["data"]?.objectOrNull() ?: root
        val providers = runCatching { envelope["providers"]?.jsonArray }.getOrNull() ?: return null
        return SyncHealthReport(providers.mapNotNull { it.parseProvider() })
    }

    private fun JsonElement.parseProvider(): SyncProviderHealth? {
        val provider = objectOrNull() ?: return null
        val name = provider.string("name")?.takeIf(String::isNotBlank) ?: return null
        val counts = provider["counts"]?.objectOrNull()?.mapNotNull { (key, value) ->
            if (key !in safeCountKeys) return@mapNotNull null
            value.jsonPrimitiveOrNull()?.longOrNull?.takeIf { it >= 0 }?.let { key to it }
        }?.toMap().orEmpty()
        return SyncProviderHealth(
            name = name,
            enabled = provider["enabled"]?.jsonPrimitiveOrNull()?.booleanOrNull ?: false,
            status = SyncProviderStatus.fromApi(provider.string("status")),
            lastAttemptSeconds = provider.epochSeconds("last_attempt"),
            lastSuccessSeconds = provider.epochSeconds("last_success"),
            lastCompletedScanSeconds = provider.epochSeconds("last_completed_scan"),
            lastPartialScanSeconds = provider.epochSeconds("last_partial_scan"),
            nextScheduledSeconds = provider.epochSeconds("next_scheduled"),
            counts = counts,
        )
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitiveOrNull()?.contentOrNull

    private fun JsonObject.epochSeconds(key: String): Long? =
        this[key]?.jsonPrimitiveOrNull()?.longOrNull?.takeIf { it >= 0 }

    private fun JsonElement.objectOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
    private fun JsonElement.jsonPrimitiveOrNull() = runCatching { jsonPrimitive }.getOrNull()
    private val JsonElement.contentOrNull: String?
        get() = runCatching { jsonPrimitive.content }.getOrNull()
}
