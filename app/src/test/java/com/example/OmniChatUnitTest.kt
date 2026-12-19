package com.example

import com.example.data.model.AiProvider
import com.example.data.remote.MemoryTagParser
import com.example.ui.components.MarkdownBlock
import com.example.ui.components.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniChatUnitTest {

    @Test
    fun detectProviderFromKeyPrefixes() {
        assertEquals(AiProvider.GEMINI, AiProvider.detectFromKey("AIzaSyDummyKey123"))
        assertEquals(AiProvider.ANTHROPIC, AiProvider.detectFromKey("sk-ant-api03-dummy"))
        assertEquals(AiProvider.OPENROUTER, AiProvider.detectFromKey("sk-or-v1-dummy"))
        assertEquals(AiProvider.GROQ, AiProvider.detectFromKey("gsk_dummykey"))
        assertEquals(AiProvider.XAI, AiProvider.detectFromKey("xai-dummykey"))
        assertEquals(AiProvider.OPENAI, AiProvider.detectFromKey("sk-proj-dummykey"))
    }

    @Test
    fun memoryTagParserExtractsAndCleansTags() {
        val raw = "Sige, tatandaan ko yan!\n\n[[REMEMBER: Preference | Prefers concise Tagalog explanations]]"
        val parsed = MemoryTagParser.extract(raw)
        assertEquals("Sige, tatandaan ko yan!", parsed.cleanDisplayText)
        assertEquals(1, parsed.extractedMemories.size)
        assertEquals("Preference" to "Prefers concise Tagalog explanations", parsed.extractedMemories.first())
    }

    @Test
    fun markdownParserExtractsCopyableCodeBlocksAndHeadings() {
        val md = """
            # Sample Code
            Here is an example:
            ```kotlin
            fun greet() = println("Hello OmniChat")
            ```
            - Item one
        """.trimIndent()
        val blocks = MarkdownParser.parse(md)
        assertTrue(blocks.any { it is MarkdownBlock.Heading && it.text == "Sample Code" })
        val codeBlock = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().first()
        assertEquals("kotlin", codeBlock.language)
        assertTrue(codeBlock.code.contains("println(\"Hello OmniChat\")"))
        assertTrue(blocks.any { it is MarkdownBlock.BulletItem && it.text == "Item one" })
    }

    @Test
    fun markdownParserHandlesHashPrefixesWithoutLooping() {
        val md = """
            #1 Priority item
            #include <stdio.h>
            ##### Level five heading
            ####
            Normal line
        """.trimIndent()
        val blocks = MarkdownParser.parse(md)
        assertTrue(blocks.isNotEmpty())
        val textCombined = blocks.filterIsInstance<MarkdownBlock.Paragraph>().joinToString("\n") { it.text }
        assertTrue(textCombined.contains("#1 Priority item"))
        assertTrue(textCombined.contains("#include <stdio.h>"))
        assertTrue(textCombined.contains("Normal line"))
    }

    @Test
    fun attachmentKindSupportsDocumentEnum() {
        val doc = com.example.data.model.MediaAttachment(
            id = "doc-1",
            localPath = "/tmp/Main.kt",
            displayName = "Main.kt",
            mimeType = "text/plain",
            kind = com.example.data.model.MediaKind.DOCUMENT,
            sizeBytes = 1024L,
        )
        assertEquals(com.example.data.model.MediaKind.DOCUMENT, doc.kind)
        assertEquals("Main.kt", doc.displayName)
    }

    @Test
    fun stripPartialStreamingTagHandlesHalfTag() {
        val partial = "Hello there!\n[[REMEMBER: Preference | Likes concise"
        assertEquals("Hello there!", MemoryTagParser.stripPartialStreamingTag(partial))
    }
}
