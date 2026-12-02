package com.cmolnar65.swimlog

import android.content.Context
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlinx.serialization.json.*

internal class ManualPoolWorkoutEditor(private val context: Context, source: JsonObject) {
    val view = column()
    private val workout = source.getValue("workout").jsonObject
    private val start = field(view, "Local start (YYYY-MM-DD HH:MM:SS)", workout, "workout_start")
    private val unit = choice(view, "Pool course", listOf("m", "yd"), workout.value("pool_length_unit"))
    private val pool = field(view, "Pool length in selected unit", workout, "original_pool_length", true)
    private val distance = field(view, "Total distance in selected unit (optional)", workout, "original_distance", true)
    private val duration = field(view, "Elapsed time in seconds (optional)", workout, "elapsed_time_ms", true, true)
    private val rows = column()
    private val segments = mutableListOf<Segment>()

    init {
        view.addView(rows)
        source.getValue("segments").jsonArray.forEach { addSegment(it.jsonObject) }
        view.addView(button("Add swim set") { addSegment(JsonObject(emptyMap())) })
        view.addView(button("Add rest") { addSegment(buildJsonObject { put("type", "rest") }) })
    }

    fun document(metadata: JsonObject): JsonObject = buildJsonObject {
        val dateTime = start.text.toString().trim()
        require(runCatching {
            LocalDateTime.parse(dateTime, DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                .withResolverStyle(ResolverStyle.STRICT))
        }.isSuccess) { "Enter a valid local start as YYYY-MM-DD HH:MM:SS." }
        val course = unit.selectedItem.toString()
        put("workout", buildJsonObject {
            put("workout_start", dateTime)
            put("pool_length_unit", course)
            put("original_distance_unit", course)
            put("original_pool_length", requireNotNull(number(pool, "Pool length", positive = true)) { "Enter the pool length." })
            number(distance, "Total distance")?.let { put("original_distance", it) }
            milliseconds(duration, "Elapsed time", allowZero = true)?.let { put("elapsed_time_ms", it) }
            put("location_id", metadata["location_id"] ?: JsonNull)
            put("notes", metadata.getValue("notes"))
        })
        put("segments", JsonArray(segments.map { it.encode() }))
    }

    private fun addSegment(row: JsonObject) {
        val segment = Segment(row)
        segments += segment
        rows.addView(segment.view)
        segment.view.addView(button("Move segment up") {
            val index = segments.indexOf(segment)
            if (index > 0) {
                segments.removeAt(index)
                segments.add(index - 1, segment)
                rows.removeView(segment.view)
                rows.addView(segment.view, index - 1)
            }
        })
        segment.view.addView(button("Remove segment") {
            segments.remove(segment)
            rows.removeView(segment.view)
        })
    }

    private inner class Segment(row: JsonObject) {
        private val rest = row.value("type") == "rest"
        val view = column().apply { addView(TextView(context).apply { text = if (rest) "Rest" else "Swim set" }) }
        private val repetitions = if (rest) null else field(view, "Repetitions", row, "repetitions", true, fallback = "1")
        private val distance = if (rest) null else field(view, "Distance per repetition", row, "distance_per_rep", true)
        private val stroke = if (rest) null else choice(view, "Stroke",
            listOf("UNKNOWN", "FR", "BR", "BACK", "FLY", "MIXED"), row.value("stroke"))
        private val timing = choice(view, "Timing type",
            listOf("unknown", "measured_rep", "measured_set", "derived", "interval"), row.value("timing_type"))
        private val repTimes = field(view, "Measured repetition times in seconds (separate with spaces)", row, "unused",
            fallback = row["rep_times_ms"]?.jsonArray.orEmpty().joinToString(" ") { seconds(it.jsonPrimitive.content) })
        private val setTime = field(view, "Set time in seconds", row, "set_time_ms", true, true)
        private val interval = field(view, "Send-off in seconds", row, "interval_ms", true, true)
        private val restTime = field(view, "Rest time in seconds", row, "rest_time_ms", true, true)
        private val notes = field(view, "Segment notes", row, "notes")

        fun encode(): JsonObject = buildJsonObject {
            val count = repetitions?.let {
                (it.text.toString().trim().toIntOrNull() ?: 0).also { value ->
                    require(value > 0) { "Enter a positive whole repetition count." }
                }
            } ?: 1
            val timingType = timing.selectedItem.toString()
            val measured = repTimes.text.toString().trim().split(Regex("\\s+")).filter(String::isNotEmpty)
            val times = if (timingType == "measured_rep") {
                require(measured.size == count) { "Enter one measured time per repetition." }
                measured.map { requireNotNull(parseMilliseconds(it, "Repetition time", false)) }
            } else emptyList()
            val set = milliseconds(setTime, "Set time")
            val sendoff = milliseconds(interval, "Send-off")
            require(timingType != "measured_set" || set != null) { "Enter a measured set time." }
            require(timingType != "interval" || sendoff != null) { "Enter a send-off time." }
            put("type", if (rest) "rest" else "active")
            put("repetitions", count)
            distance?.let { put("distance_per_rep", requireNotNull(number(it, "Distance per repetition", true)) { "Enter distance per repetition." }) }
            put("stroke", stroke?.selectedItem?.toString() ?: rowStrokeForRest)
            put("timing_type", timingType)
            put("rep_times_ms", JsonArray(times.map { JsonPrimitive(it) }))
            set?.let { put("set_time_ms", it) }
            sendoff?.let { put("interval_ms", it) }
            milliseconds(restTime, "Rest time")?.let { put("rest_time_ms", it) }
            put("notes", notes.text.toString())
        }
        private val rowStrokeForRest = row.value("stroke").ifBlank { "UNKNOWN" }
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun button(label: String, action: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun choice(parent: LinearLayout, label: String, options: List<String>, selected: String): Spinner {
        parent.addView(TextView(context).apply { text = label })
        return Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(options.indexOf(selected).coerceAtLeast(0))
            parent.addView(this)
        }
    }

    private fun field(parent: LinearLayout, label: String, row: JsonObject, key: String,
        numeric: Boolean = false, time: Boolean = false, fallback: String = ""): EditText {
        parent.addView(TextView(context).apply { text = label })
        val value = row.value(key).ifBlank { fallback }
        return EditText(context).apply {
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            if (key == "notes") minLines = 2 else setSingleLine(true)
            setText(if (time) seconds(value) else value)
            parent.addView(this)
        }
    }

    private fun number(input: EditText, label: String, positive: Boolean = false): Double? {
        val value = input.text.toString().trim().replace(',', '.')
        if (value.isEmpty()) return null
        val parsed = value.toDoubleOrNull()
        require(parsed != null && parsed.isFinite() && (if (positive) parsed > 0 else parsed >= 0)) { "$label is invalid." }
        return parsed
    }

    private fun milliseconds(input: EditText, label: String, allowZero: Boolean = false) =
        parseMilliseconds(input.text.toString().trim(), label, allowZero)

    private fun parseMilliseconds(value: String, label: String, allowZero: Boolean): Long? {
        if (value.isEmpty()) return null
        val result = runCatching { value.replace(',', '.').toBigDecimal().movePointRight(3).longValueExact() }.getOrNull()
        require(result != null && result >= (if (allowZero) 0L else 1L)) {
            "$label must be valid seconds, with up to three decimal places."
        }
        return result
    }

    private fun seconds(value: String) = value.toLongOrNull()?.let {
        java.math.BigDecimal.valueOf(it, 3).stripTrailingZeros().toPlainString()
    }.orEmpty()

    private fun JsonObject.value(key: String) = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
}
