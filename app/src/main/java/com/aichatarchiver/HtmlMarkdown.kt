package com.aichatarchiver

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

internal fun escapeText(text: String): String =
    text.replace(Regex("""[\\`*_{}\[\]<>#|]""")) { "\\" + it.value }
        .replace(Regex("""(?m)^(\s*)([-+]|\d+\.)(?=\s)""")) { match ->
            val marker = match.groupValues[2]
            match.groupValues[1] + marker.dropLast(1) + "\\" + marker.last()
        }

internal object HtmlMarkdown {
    fun convert(element: Element): String {
        val content = element.clone()
        content.select("button:not([role=checkbox]), script, style, [hidden], [aria-hidden=true], .code-block-decoration, .code-block-header, .code-block-footer, copy-button").remove()
        for (box in content.select("input[type=checkbox], [role=checkbox], li[data-checked], li[aria-checked]")) {
            val checked = box.hasAttr("checked") || box.attr("aria-checked") == "true" ||
                box.attr("data-checked") == "true" || box.attr("data-state") == "checked"
            val marker = if (checked) "[x]" else "[ ]"
            val item = box.closest("li")
            if (item != null) {
                item.attr("data-archive-task", marker)
                if (item != box) box.unwrap()
            } else {
                box.tagName("archive-checkbox").attr("data-archive-task", marker)
            }
        }
        return if (content.normalName() in setOf("ul", "ol")) list(content).trim() else children(content).trim()
    }

    private fun children(node: Element): String = node.childNodes().joinToString("") { render(it) }

    private fun render(node: Node): String {
        if (node is TextNode) return escapeText(node.wholeText.replace(Regex("""\s+"""), " "))
        if (node !is Element) return ""
        val tag = node.normalName()
        return when (tag) {
            "archive-checkbox" -> "\n\n- " + node.attr("data-archive-task") + " " + children(node).trim()
            "pre" -> codeBlock(node)
            "code" -> inlineCode(node.wholeText())
            "p", "div", "section", "article" -> block(children(node).trim())
            "br" -> "  \n"
            "hr" -> block("---")
            "b", "strong" -> wrap(children(node), "**")
            "i", "em" -> wrap(children(node), "*")
            "s", "del" -> wrap(children(node), "~~")
            "a" -> destination(node, "href")?.let { "[${children(node).trim()}](<$it>)" } ?: children(node)
            "img" -> image(node) ?: escapeText(node.attr("alt").ifBlank { "[Görsel paylaşımda yok]" })
            "blockquote" -> block(children(node).trim().lines().joinToString("\n") { "> $it" })
            "ul", "ol" -> list(node)
            "table" -> table(node)
            "h1", "h2", "h3", "h4", "h5", "h6" -> block("#".repeat(tag.last().digitToInt()) + " " + children(node).trim())
            else -> children(node)
        }
    }

    fun image(node: Element): String? {
        val source = listOf("data-src", "src", "data-original").firstNotNullOfOrNull { key ->
            node.attr(key).takeIf { it.startsWith("data:image/", true) }
                ?: node.absUrl(key).takeIf { node.attr(key).isNotBlank() && (it.startsWith("https://", true) || it.startsWith("http://", true)) }
        } ?: return null
        return imageMarkdown(source, node.attr("alt"))
    }

    private fun block(text: String) = if (text.isBlank()) "" else "\n\n$text\n\n"

    private fun wrap(text: String, marker: String): String {
        val content = text.trim()
        if (content.isEmpty()) return text
        return text.takeWhile(Char::isWhitespace) + marker + content + marker + text.takeLastWhile(Char::isWhitespace)
    }

    private fun destination(node: Element, attribute: String): String? {
        val value = node.absUrl(attribute).ifEmpty { node.attr(attribute) }
        if (!(value.startsWith("https://", true) || value.startsWith("http://", true) ||
                (attribute == "href" && (value.startsWith("mailto:", true) || value.startsWith("#"))))) return null
        return value.replace("<", "%3C").replace(">", "%3E").replace(" ", "%20")
            .replace("\n", "%0A").replace("\r", "%0D").replace("\\", "%5C")
    }

    private fun fence(text: String, min: Int) = "`".repeat(
        maxOf(min, (Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0) + 1)
    )

    private fun inlineCode(text: String): String {
        val marker = fence(text, 1)
        val padding = if (text.startsWith('`') || text.endsWith('`') ||
            (text.startsWith(' ') && text.endsWith(' ') && text.isNotBlank())) " " else ""
        return "$marker$padding$text$padding$marker"
    }

    private fun codeBlock(node: Element): String {
        val code = node.selectFirst("code") ?: node
        val language = code.attr("data-code-language").takeIf { it.matches(Regex("[A-Za-z0-9_+.-]+")) }
            ?: (code.classNames() + node.classNames()).firstNotNullOfOrNull {
            Regex("(?:language|lang)-([A-Za-z0-9_+.-]+)").matchEntire(it)?.groupValues?.get(1)
        }.orEmpty()
        val text = code.wholeText()
        val marker = fence(text, 3)
        return block("$marker$language\n$text" + (if (text.endsWith('\n')) "" else "\n") + marker)
    }

    private fun list(node: Element): String {
        val start = node.attr("start").toIntOrNull() ?: 1
        return block(node.children().filter { it.normalName() == "li" }.mapIndexed { index, item ->
            val marker = if (node.normalName() == "ol") "${start + index}. " else "- "
            val task = item.attr("data-archive-task").let { if (it.isEmpty()) "" else "$it " }
            val parts = children(item).trim().lines()
            marker + task + parts.first() + parts.drop(1).joinToString("") { line ->
                "\n" + if (line.isBlank()) "" else " ".repeat(marker.length) + line
            }
        }.joinToString("\n"))
    }

    private fun table(node: Element): String {
        val rows = node.select("tr").filter { it.closest("table") === node }.map { row ->
            row.children().filter { it.normalName() in setOf("td", "th") }
        }.filter { it.isNotEmpty() }
        val width = rows.maxOfOrNull { it.size } ?: return ""
        val hasHeader = rows.first().any { it.normalName() == "th" }
        val rendered = rows.map { row ->
            (0 until width).joinToString(" | ", "| ", " |") { index ->
                row.getOrNull(index)?.let {
                    children(it).trim().replace(Regex("""\s*\n\s*"""), "<br>")
                        .replace(Regex("""(?<!\\)\|"""), "\\|")
                }.orEmpty()
            }
        }
        val header = if (hasHeader) rendered.first() else List(width) { "" }.joinToString(" | ", "| ", " |")
        val separator = List(width) { index ->
            val cell = rows.first().getOrNull(index)
            when (cell?.attr("align")?.lowercase()) {
                "left" -> ":---"
                "right" -> "---:"
                "center" -> ":---:"
                else -> "---"
            }
        }.joinToString(" | ", "| ", " |")
        return block((listOf(header, separator) + if (hasHeader) rendered.drop(1) else rendered).joinToString("\n"))
    }
}
