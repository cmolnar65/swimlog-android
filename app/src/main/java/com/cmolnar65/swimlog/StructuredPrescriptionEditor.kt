package com.cmolnar65.swimlog

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.serialization.json.*

internal class StructuredPrescriptionEditor(context: Context, initial: JsonObject?, preferredUnit: String) {
    private val context = context
    val view = column()
    private val yards = CheckBox(context).apply {
        text = "Use yards (unchecked uses meters)"
        isChecked = (initial?.get("unit")?.jsonPrimitive?.content ?: preferredUnit) == "yd"
    }
    private val sections = Group(listOf("section"), initial?.get("sections")?.jsonArray.orEmpty(), 0, false)

    init {
        view.addView(yards)
        view.addView(sections.view)
        if (initial == null) sections.add("section")
    }

    fun document(): JsonObject = buildJsonObject {
        put("version", 1)
        put("unit", if (yards.isChecked) "yd" else "m")
        put("sections", sections.nodes())
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun button(label: String, clicked: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { clicked() }
    }
    private fun label(type: String) = type.replaceFirstChar(Char::uppercase)

    private inner class Group(types: List<String>, initial: List<JsonElement>, private val depth: Int, private val inLadder: Boolean) {
        val view = column()
        private val rows = column()
        private val items = mutableListOf<Node>()

        init {
            view.addView(rows)
            initial.forEach {
                val node = it.jsonObject
                add(node.getValue("type").jsonPrimitive.content, node)
            }
            val allowed = if (depth >= 8) types.filter { it == "step" } else types
            view.addView(button(if (allowed.size == 1) "Add ${allowed.first()}" else "Add item") {
                if (allowed.size == 1) add(allowed.first())
                else AlertDialog.Builder(context).setTitle("Add item")
                    .setItems(allowed.map(::label).toTypedArray()) { _, index -> add(allowed[index]) }.show()
            })
        }

        fun add(type: String, initial: JsonObject? = null) {
            val node = Node(type, initial, depth, inLadder)
            items += node
            rows.addView(node.view)
            node.view.addView(button("Move ${type} up") {
                val index = items.indexOf(node)
                if (index > 0) {
                    items.removeAt(index)
                    items.add(index - 1, node)
                    rows.removeView(node.view)
                    rows.addView(node.view, index - 1)
                }
            })
            node.view.addView(button("Remove $type") {
                AlertDialog.Builder(context).setMessage("Remove this $type from the draft?")
                    .setNegativeButton("Keep", null).setPositiveButton("Remove") { _, _ ->
                        items.remove(node)
                        rows.removeView(node.view)
                    }.show()
            })
        }

        fun nodes(): JsonArray {
            require(items.isNotEmpty()) { "Add at least one item to each section, repeat, and ladder." }
            return JsonArray(items.map { it.encode() })
        }
    }

    private inner class Node(private val type: String, private val initial: JsonObject?, depth: Int, inLadder: Boolean) {
        val view = column().apply {
            val indent = (12 * resources.displayMetrics.density).toInt()
            if (depth > 0) setPadding(indent, 0, 0, 0)
            addView(TextView(context).apply { text = label(type) })
        }
        private fun field(key: String, title: String, fallback: String = "", number: Boolean = false): EditText {
            view.addView(TextView(context).apply { text = title })
            return EditText(context).apply {
                hint = title
                if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setSingleLine(true)
                setText(initial?.get(key)?.jsonPrimitive?.contentOrNull ?: fallback)
                view.addView(this)
            }
        }
        private val name = if (type == "section") field("label", "Section name", "Main set") else null
        private val count = if (type == "repeat") field("count", "Repeat count", "2", true) else null
        private val distance = if (type == "step") field("distance", "Distance", "100", true) else null
        private val strokes = if (inLadder) listOf("FR", "BR", "BK", "FL") else listOf("FR", "BR", "BK", "FL", "MX")
        private val stroke = if (type == "step") android.widget.Spinner(context).apply {
            val names = listOf("Freestyle", "Breaststroke", "Backstroke", "Butterfly", "Mixed")
            adapter = android.widget.ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, names.take(strokes.size))
            setSelection(strokes.indexOf(initial?.get("stroke")?.jsonPrimitive?.content.orEmpty()).coerceAtLeast(0))
            view.addView(this)
        } else null
        private val description = field("description", "Description (optional)")
        private val pace = field("pace", "Pace (optional)")
        private val rest = field("rest", "Rest (optional, 0 for no rest)")
        private val drill = if (type == "step") CheckBox(context).apply {
            text = "Drill"
            isChecked = initial?.get("drill")?.jsonPrimitive?.booleanOrNull == true
            view.addView(this)
        } else null
        private val equipment = if (type == "step") EditText(context).apply {
            hint = "Equipment (comma separated)"
            setSingleLine(true)
            setText(initial?.get("equipment")?.jsonArray.orEmpty().joinToString(", ") { it.jsonPrimitive.content })
            view.addView(this)
        } else null
        private val childKey = if (type == "ladder") "rungs" else "children"
        private val children = if (type == "step") null else Group(
            if (type == "ladder" || inLadder) listOf("step", "repeat") else listOf("step", "repeat", "ladder"),
            initial?.get(childKey)?.jsonArray.orEmpty(), depth + 1, inLadder || type == "ladder",
        ).also { view.addView(it.view) }

        fun encode(): JsonObject = buildJsonObject {
            put("type", type)
            name?.let {
                val value = it.text.toString().trim()
                require(value.isNotEmpty()) { "Enter a section name." }
                put("label", value)
            }
            count?.let {
                val value = it.text.toString().toIntOrNull()
                require(value != null && value in 1..100) { "Enter a repeat count from 1 to 100." }
                put("count", value)
            }
            distance?.let {
                val value = it.text.toString().replace(',', '.').toDoubleOrNull()
                require(value != null && value > 0 && value <= 100000) { "Enter a step distance from above zero through 100,000." }
                put("distance", value)
            }
            stroke?.let { put("stroke", strokes[it.selectedItemPosition]) }
            drill?.let { put("drill", it.isChecked) }
            equipment?.let {
                put("equipment", JsonArray(it.text.split(',').map(String::trim).filter(String::isNotEmpty).map(::JsonPrimitive)))
            }
            for ((key, input) in listOf("description" to description, "pace" to pace, "rest" to rest)) {
                val value = input.text.toString().trim()
                if (value.isNotEmpty()) put(key, value)
            }
            children?.let { put(childKey, it.nodes()) }
        }
    }
}
