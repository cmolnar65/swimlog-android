package com.cmolnar65.swimlog.account

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val LOCATION_JSON = Json { ignoreUnknownKeys = true }

internal data class SwimLocation(
    val id: Long,
    val name: String,
    val poolLength: Double?,
    val poolUnit: String?,
)

internal object LocationResponseParser {
    fun parseCreated(raw: String): SwimLocation? {
        val row = runCatching { LOCATION_JSON.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return null
        val id = row["id"]?.jsonPrimitive?.longOrNull ?: return null
        val name = row["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return null
        return SwimLocation(id, name, row["pool_length"]?.jsonPrimitive?.doubleOrNull, row["pool_unit"]?.jsonPrimitive?.contentOrNull)
    }

    fun createPayload(name: String, poolLength: String?, poolUnit: String?): String = buildJsonObject {
        put("name", JsonPrimitive(name.trim()))
        poolLength?.trim()?.takeIf(String::isNotEmpty)?.let { put("pool_length", JsonPrimitive(it)) }
        poolUnit?.takeIf { !poolLength.isNullOrBlank() }?.let { put("pool_unit", JsonPrimitive(it)) }
    }.toString()

    fun parse(raw: String): List<SwimLocation> {
        val root = runCatching { LOCATION_JSON.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        return (runCatching { root["locations"]?.jsonArray }.getOrNull() ?: JsonArray(emptyList())).mapNotNull { element ->
            val row = runCatching { element.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = row["id"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            val name = row["name"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            SwimLocation(
                id = id,
                name = name,
                poolLength = row["pool_length"]?.jsonPrimitive?.doubleOrNull,
                poolUnit = row["pool_unit"]?.jsonPrimitive?.contentOrNull,
            )
        }.sortedBy { it.name.lowercase() }
    }
}
