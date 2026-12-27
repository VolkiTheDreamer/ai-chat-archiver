package com.aichatarchiver

import com.google.gson.Gson
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class ChatGptChecklistCardsTest {
    private val link = ShareLink(Provider.CHATGPT, "sample")
    private val groups = (1..5).joinToString(",", "[", "]") { n ->
        """{name:"Grup $n",items:["A $n","B $n","C $n","D $n"]}"""
    }
    private val slot = "## Haftalık plan\n\n/\n\n[Markdown kopyala]"
    private val fallback = "```md\n- [ ] Örnek\n```\n\n$slot\n\n# Sonraki bölüm"

    // A small, synthetic copy of the binding pattern. No real conversation data.
    private fun parse(
        literal: String = groups, text: String = fallback, binding: String = "rows",
        caption: String = " Markdown kopyala"
    ): Conversation {
        val code = """
            const unrelated = [{name:"Gizli",items:["Gizli görev"]}];
            const rows = __dilSafe(()=>($literal),undefined)
            const [selected,setSelected] = DIL.useState({},{key:"selected"})
            return __dil.jsx("card",null,
                __dil.jsx("title",{"size":"lg"},__dilConstants["71"]),
                __dilSafe(()=>(($binding).map((phase,i)=>__dil.jsx("box",null,
                    __dilSafe(()=>(i+1),null),__dilSafe(()=>(phase.name),null),
                    __dilSafe(()=>((phase.items).map((task,j)=>__dilSafe(()=>(__dil.jsx("checkbox",{"checked":!!selected[`${'$'}{i}-${'$'}{j}`]},task)),null))),[])
                ))),[]),
                __dil.jsx("button",{"onClick":()=>GenUI.copy(rows.map(p=>p.name))},__dilConstants["74"]))
        """.trimIndent()
        val dil = mapOf(
            "code" to code, "constants" to mapOf("71" to "Haftalık plan", "74" to caption),
            "viewState" to mapOf("root" to mapOf("selected" to mapOf("0-1" to true, "4-3" to true))),
            "fallbackMarkdown" to text
        )
        val html = """<script id="__WEB_MOBILE_DATA__">{"conversation":{"messages":[
            {"role":"user","content":"Planla"},
            {"role":"assistant","source":{"dil":${Gson().toJson(dil)}}}
        ]}}</script>"""
        return ChatGptConversationParser().parse(html)
    }

    @Test fun recoversTwentyTasksInOrderBetweenCodeSampleAndNextHeading() {
        val conversation = parse()
        assertFalse(conversation.incomplete)
        val archive = archive(link, conversation)
        val preview = Jsoup.parse(archive.previewHtml())
        val boxes = preview.select("input[type=checkbox]")
        assertEquals(20, boxes.size)
        assertEquals(listOf(1, 19), boxes.indices.filter { boxes[it].hasAttr("checked") })
        assertEquals((1..5).map { "$it. Grup $it" }, preview.select("strong").map { it.text() })
        assertEquals("- [ ] Örnek", preview.select("pre code").text())
        val local = ByteArrayOutputStream().also(archive::writeLocal).toString("UTF-8")
        assertEquals(local, archive.githubMarkdown())
        assertTrue(local.contains("## Haftalık plan\n\n**1\\. Grup 1**"))
        assertTrue(local.contains("- [x] D 5\n\n# Sonraki bölüm"))
        assertFalse(local.contains("Markdown kopyala"))
        assertFalse(local.contains("Gizli"))
    }

    @Test fun handlesQuotedPunctuationAndTreatsLabelsAsLiteralText() {
        val conversation = parse("""[{name:"Bölüm",items:["Dizi ] ve \"tırnak\"","![resim](https://example.org)"]}]""")
        val doc = Jsoup.parse(archive(link, conversation).previewHtml())
        assertEquals(2, doc.select("input").size)
        assertTrue(doc.text().contains("Dizi ] ve \"tırnak\""))
        assertTrue(doc.select("img").isEmpty())
    }

    @Test fun leavesUnknownOrDynamicDataUntouchedAndWarns() {
        for (literal in listOf("""[{name:"Bölüm",items:[loadTasks()]}]""", "[...rows]", "[[[[[[]]]]]]", "[]")) {
            val result = parse(literal)
            assertTrue(result.incomplete)
            assertEquals(fallback, result.messages.last().markdown)
        }
        assertTrue(parse(binding = "unknown").incomplete)
    }

    @Test fun doesNotReplaceUnrelatedMarkdownOrDuplicateAnExistingList() {
        val withTasks = "## Haftalık plan\n\n- [x] Güncelle"
        assertEquals(withTasks, parse(text = withTasks).messages.last().markdown)
        val sample = "```markdown\n$slot\n```"
        assertEquals(sample, parse(text = sample).messages.last().markdown)
        val both = parse(text = "$sample\n\n$fallback").messages.last().markdown
        assertTrue(both.startsWith(sample))
        assertTrue(both.contains("- [x] D 5"))
        assertEquals(fallback, parse(caption = "Başka").messages.last().markdown)
        val ambiguous = "$fallback\n\n$slot"
        assertEquals(ambiguous, parse(text = ambiguous).messages.last().markdown)
    }
}
