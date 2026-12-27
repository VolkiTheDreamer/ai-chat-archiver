package com.aichatarchiver

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.commonmark.node.Heading
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

/**
 * Some public shares serialize a checklist as a DIL card. The fallback contains
 * only its heading, "/" and a copy button. Read the literal data bound to the
 * two nested maps, without evaluating expressions or running the page.
 */
internal object ChatGptChecklistCards {
    data class Result(val markdown: String, val incomplete: Boolean)

    private const val CARD = "__dil.jsx(\"card\","
    private const val BOX = "__dil.jsx(\"checkbox\","
    private val titleId = Regex("""__dil\.jsx\("title",[^)]{1,256}__dilConstants\["(\d+)"\]""")
    private val groupLoop = Regex("""\((\w+)\)\.map\(\((\w+),(\w+)\)=>""")
    private val itemLoop = Regex("""\((\w+)\.(items|tasks)\)\.map\(\((\w+),(\w+)\)=>""")
    private val checked = Regex(""""checked":!!(\w+)\[`\$\{(\w+)\}([-_:])\$\{(\w+)\}`\]""")
    private val ref = Regex("""__dilConstants\["(\d+)"\]""")
    private val placeholder = Regex("""(?m)^#{1,6} ([^\r\n]+)\r?\n\s*+/\r?\n\s*+\[([^\r\n]+)\]\r?$""")
    private val parser = Parser.builder().includeSourceSpans(IncludeSourceSpans.BLOCKS).build()

    fun restore(dil: JsonObject, text: String): Result {
        val code = dil.field("code") ?: return Result(text, false)
        if (BOX !in code || CARD !in code) return Result(text, false)
        val constants = dil.get("constants") as? JsonObject ?: return Result(text, true)
        val root = (dil.get("viewState") as? JsonObject)?.get("root") as? JsonObject
        // A sample in a fenced code block can look exactly like the fallback.
        val headings = generateSequence(parser.parse(text).firstChild) { it.next }
            .filterIsInstance<Heading>().mapNotNull { it.sourceSpans.firstOrNull()?.inputIndex }.toSet()
        val slots = placeholder.findAll(text).filter { it.range.first in headings }.groupBy { it.groupValues[1] }
        if (slots.isEmpty()) return Result(text, false)
        val replacements = mutableMapOf<Int, String>()
        var incomplete = false
        for (card in code.splitToSequence(CARD).drop(1)) {
            val box = card.indexOf(BOX)
            if (box < 0) continue
            val titleKey = titleId.find(card)?.groupValues?.get(1) ?: continue
            val title = constants.field(titleKey) ?: continue
            val matches = slots[title] ?: continue
            if (matches.size != 1) {
                incomplete = true
                continue
            }
            val slot = matches.single()
            // Only remove a copy control when its caption belongs to this card.
            val button = card.indexOf("GenUI.copy(", box)
            val caption = if (button < 0) null else ref.find(card, button)?.groupValues?.get(1)?.let { constants.field(it) }
            val list = if (caption?.trim() == slot.groupValues[2].trim()) readList(code, card, box, root) else null
            if (list == null) incomplete = true
            else replacements[slot.range.first] = slot.value.substringBefore('\n').trimEnd() + "\n\n" + list
        }
        return Result(placeholder.replace(text) { replacements[it.range.first] ?: it.value }, incomplete)
    }

    private fun readList(code: String, card: String, box: Int, root: JsonObject?): String? {
        val before = card.substring(0, box)
        val (array, group, groupIndex) = groupLoop.findAll(before).lastOrNull()?.destructured ?: return null
        val (owner, field, item, itemIndex) = itemLoop.findAll(before).lastOrNull()?.destructured ?: return null
        if (owner != group || !card.substring(box).substringBefore(")),null").endsWith("},$item")) return null
        val (state, first, separator, second) = checked.find(card, box)?.destructured ?: return null
        if (first != groupIndex || second != itemIndex) return null
        val done = root?.get(state) as? JsonObject
        val groups = literalArray(code, array) ?: return null
        val numbered = "($groupIndex+1)" in before
        val nameKey = listOf("name", "title", "heading", "label").firstOrNull { "($group.$it)" in before }
            ?: return null
        return groups.mapIndexed { i, value ->
            val section = value as? JsonObject ?: return null
            val name = section.field(nameKey) ?: return null
            val heading = escapeText(if (numbered) "${i + 1}. $name" else name)
            val items = section.get(field) as? JsonArray ?: return null
            if (items.isEmpty) return null
            val tasks = items.mapIndexed { j, task ->
                val label = task.plainString()?.takeIf(String::isNotBlank) ?: return null
                val mark = if (done?.get("$i$separator$j")?.toString() == "true") "x" else " "
                "- [$mark] " + escapeText(label.trim()).replace("\n", "\n  ")
            }
            "**$heading**\n\n" + tasks.joinToString("\n")
        }.joinToString("\n\n").ifEmpty { null }
    }

    // JSON plus unquoted property names. Bound both size and nesting, and
    // reject variable references, calls, interpolated strings and spread syntax.
    private val token = Regex("""\s*+(?:"(?:[^"\\]++|\\.)*+"|([a-zA-Z_]\w*)\s*+(?=:)|[\[\]{},:])""")
    private fun literalArray(code: String, name: String): JsonArray? {
        if (name.length > 128) return null
        val declaration = Regex("""\bconst\s+$name\s*=\s*(?:__dilSafe\(\(\)=>\(\s*)?(?=\[)""")
            .find(code) ?: return null
        val start = declaration.range.last + 1
        var pos = start
        var depth = 0
        val json = StringBuilder()
        do {
            val match = token.matchAt(code, pos) ?: return null
            pos = match.range.last + 1
            if (pos - start > 256 * 1024) return null
            val key = match.groups[1]?.value
            val value = match.value.trimStart()
            when (value.first()) {
                '[', '{' -> if (++depth > 4) return null
                ']', '}' -> depth--
            }
            if (key != null) json.append('"').append(key).append('"') else json.append(value)
        } while (depth > 0)
        if (!code.startsWith("),undefined)", pos) && code.getOrNull(pos) !in listOf(';', '\n', '\r')) return null
        return runCatching { JsonParser.parseString(json.toString()) as? JsonArray }.getOrNull()
    }
}
