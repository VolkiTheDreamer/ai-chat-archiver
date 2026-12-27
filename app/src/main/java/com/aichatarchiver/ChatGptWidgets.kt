package com.aichatarchiver

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject

// The public share's fallbackMarkdown omits some rendered components. Only read
// their serialized results and constants, never evaluate the page's DIL code.
internal class ChatGptWidgets(private var text: String) {
    private val inserts = sortedMapOf<Int, MutableList<String>>()
    private val emitted = mutableSetOf<String>()
    private val imageUrls = mutableSetOf<String>()
    private val lines by lazy { anchorLines(text) }
    var missingImage = false
        private set
    var missingTasks = false
        private set

    fun readSource(source: JsonObject) {
        val dil = source.get("dil") as? JsonObject
        if (dil != null) {
            // Restore cards before calculating positions for images in the same message.
            val cards = ChatGptChecklistCards.restore(dil, text)
            text = cards.markdown
            missingTasks = cards.incomplete
        }
        val app = dil?.get("appData") as? JsonObject
        val ui = app?.get("opGenui") as? JsonObject
        val constants = dil?.get("constants") as? JsonObject
        val components = ui?.get("componentResults") as? JsonObject
        if (components != null) {
            val positions = constants?.entrySet().orEmpty().mapNotNull { (key, value) ->
                val index = key.toIntOrNull() ?: return@mapNotNull null
                val id = value.plainString() ?: return@mapNotNull null
                if (components.has(id)) id to index else null
            }.toMap()
            for ((id, component) in components.entrySet()) {
                val obj = component as? JsonObject ?: continue
                if (obj.get("isHidden")?.toString() == "true") continue
                val state = obj.get("state") as? JsonObject ?: obj
                val name = obj.field("componentName") ?: continue
                val index = positions[id]
                readWidget(name, state, if (index != null && constants != null) position(constants, index) else text.length)
            }
        }
        readReferences(source.get("references"))
    }

    fun readReferences(references: JsonElement?) {
        for (entry in references as? JsonArray ?: return) {
            val reference = entry as? JsonObject ?: continue
            if (reference.get("isHidden")?.toString() == "true" || reference.field("type") == "hidden") continue
            val data = reference.get("data") as? JsonObject ?: reference
            val widget = data.get("data") as? JsonObject ?: data
            val type = widget.field("widget_type", "widgetType") ?: data.field("category", "type")
                ?: reference.field("type") ?: continue
            readWidget(type, widget, text.length)
        }
    }

    private fun readWidget(name: String, state: JsonObject, position: Int) {
        val kind = name.lowercase().replace("_", "").replace("-", "")
        when (kind) {
            "asyncimage", "image", "imageinline", "imagegroup", "imagecarousel", "imagegallery", "generatedimage" -> {
                val pictures = state.get("images") as? JsonArray ?: state.get("items") as? JsonArray
                if (pictures == null) addImage(state, position)
                else if (pictures.isEmpty) missingImage = true
                else pictures.forEach { addImage(it, position) }
            }
            "checklist", "tasklist", "todolist", "checklistblock" -> {
                val tasks = checklist(state.get("checklist") ?: state)
                if (tasks == null) missingTasks = true else add(tasks, position)
            }
        }
    }

    private fun addImage(image: JsonElement, position: Int) {
        val markdown = sharedImage(image, Provider.CHATGPT, imageField = true)
        if (markdown == null) {
            missingImage = true
            return
        }
        val url = markdown.substringAfter("](<").removeSuffix(">)")
        if (imageUrls.add(url) && !text.contains("](<$url>)") && !text.contains("]($url)")) add(markdown, position)
    }

    private fun add(markdown: String, position: Int) {
        if (emitted.add(markdown) && !text.contains(markdown)) {
            inserts.getOrPut(position) { mutableListOf() }.add(markdown)
        }
    }

    fun markdown(): String {
        if (inserts.isEmpty()) return text
        return buildString {
            var offset = 0
            for ((position, blocks) in inserts) {
                append(text, offset, position)
                append("\n\n")
                append(blocks.joinToString("\n\n"))
                append("\n\n")
                offset = position
            }
            append(text, offset, text.length)
        }.trim()
    }

    // Constants follow display order. Anchor a component to a unique adjacent
    // line of prose, or keep it at the end of this message if alignment is ambiguous.
    private fun position(constants: JsonObject, index: Int): Int {
        for (distance in 1..4) {
            val before = constants.get((index - distance).toString())?.plainString()
            if (before != null) lines[normalize(before)]?.let { return it.last + 1 }
            val after = constants.get((index + distance).toString())?.plainString()
            if (after != null) lines[normalize(after)]?.let { return it.first }
        }
        return text.length
    }

    private fun anchorLines(markdown: String): Map<String, IntRange?> {
        val result = mutableMapOf<String, IntRange?>()
        var offset = 0
        var fence: String? = null
        for (line in markdown.split('\n')) {
            val start = offset
            offset += line.length + 1
            val trimmed = line.trimStart()
            if (fence != null) {
                if (trimmed.startsWith(fence) && trimmed.trimEnd().all { it == trimmed.first() }) fence = null
                continue
            }
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                fence = trimmed.takeWhile { it == trimmed.first() }
                continue
            }
            if (line.startsWith("    ") || trimmed.startsWith('|') || trimmed.startsWith('>')) continue
            val key = normalize(line)
            if (key.length >= 4) result[key] = if (result.containsKey(key)) null else start until (offset - 1)
        }
        return result
    }

    private fun normalize(value: String) = value.trim().trimStart('#').trim().trim('*').replace("\\", "")
}
