package com.cmolnar65.swimlog.account

import kotlinx.serialization.json.*

internal data class StructuredPrescription(val id: Long, val title: String, val lines: List<String>, val document: JsonObject, val locked: Boolean, val hidden: Boolean)

internal object StructuredPrescriptions {
    fun distance(document: JsonObject): Double =
        document.getValue("sections").jsonArray.sumOf { nodeDistance(it.jsonObject) }

    private fun nodeDistance(node: JsonObject): Double = when (node.getValue("type").jsonPrimitive.content) {
        "step" -> node.getValue("distance").jsonPrimitive.double
        "ladder" -> node.getValue("rungs").jsonArray.sumOf { nodeDistance(it.jsonObject) }
        "repeat" -> node.getValue("count").jsonPrimitive.int *
            node.getValue("children").jsonArray.sumOf { nodeDistance(it.jsonObject) }
        else -> node.getValue("children").jsonArray.sumOf { nodeDistance(it.jsonObject) }
    }

    fun linked(raw: String): StructuredPrescription? =
        Json.parseToJsonElement(raw).jsonObject.getValue("structure").let {
            if (it == JsonNull) null else parse(it.jsonObject)
        }

    fun library(raw: String): List<StructuredPrescription> =
        Json.parseToJsonElement(raw).jsonObject.getValue("structured_workouts").jsonArray.map { parse(it.jsonObject) }

    fun preview(row: JsonObject) = parse(row, 0L)

    private fun parse(row: JsonObject, previewId: Long? = null): StructuredPrescription {
        val document = row.getValue("document").jsonObject
        val unit = document.getValue("unit").jsonPrimitive.content
        val lines = buildList {
            document.getValue("sections").jsonArray.forEach { appendNode(it.jsonObject, unit, 0) }
        }
        return StructuredPrescription(
            previewId ?: row.getValue("id").jsonPrimitive.long,
            row.getValue("title").jsonPrimitive.content,
            lines,
            document,
            row["locked"]?.jsonPrimitive?.booleanOrNull == true,
            row["hidden"]?.jsonPrimitive?.booleanOrNull == true,
        )
    }

    private fun MutableList<String>.appendNode(node: JsonObject, unit: String, depth: Int) {
        fun value(key: String) = node[key]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)
        val type = value("type")
        val heading = when (type) {
            "section" -> value("label") ?: "Section"
            "repeat" -> "${value("count")} ×"
            "ladder" -> "Ladder"
            "step" -> "${value("distance")} $unit ${value("stroke").orEmpty()}".trim()
            else -> "Workout item"
        }
        val equipment = node["equipment"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
        val details = listOfNotNull(
            heading, value("description"), value("pace")?.let { "Pace $it" },
            value("rest")?.let { if (it == "0") "No rest" else "Rest $it" },
            "Drill".takeIf { value("drill") == "true" },
            equipment.joinToString(", ").takeIf(String::isNotBlank),
        )
        add("  ".repeat(depth) + details.joinToString(" · "))
        node[if (type == "ladder") "rungs" else "children"]?.jsonArray.orEmpty().forEach {
            appendNode(it.jsonObject, unit, depth + 1)
        }
    }
}
