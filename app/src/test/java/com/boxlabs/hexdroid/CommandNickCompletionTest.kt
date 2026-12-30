package com.boxlabs.hexdroid

import org.junit.Assert.*
import org.junit.Test

class CommandNickCompletionTest {
    private val decorated=NickCompletionStyle(startTemplate="«{nick}»: ",middleTemplate="[{nick}] 💜 ",colors="4,9",bold=true)
    @Test fun everyCommandArgumentCompletesWithoutTemplateOrStyle() {
        for (draft in listOf("/msg Bob Al","/notice Bob Al","/me Al","/action Al","/say Al","/kick #room Al","/custom Al")) {
            val first=advanceNickCompletion(draft,draft.length,listOf("Alice","Alfred"),null,style=decorated)!!
            assertEquals(draft.dropLast(2)+"Alfred ",first.text)
            assertFalse(first.text.any { it.isISOControl() })
            val next=advanceNickCompletion(first.text,first.cursor,listOf("Alice","Alfred"),first,style=decorated)!!
            assertEquals(draft.dropLast(2)+"Alice ",next.text)
            assertEquals(first.text,advanceNickCompletion(next.text,next.cursor,listOf("Alice","Alfred"),next,backwards=true,style=decorated)!!.text)
        }
    }
    @Test fun commandDetectionRemovesOnlyLeadingStyleAndPreservesTheBody() {
        val command="/notice Alice \u000309hola\u000f"
        assertEquals(command,slashCommandText("\u000304,01\u0002"+command))
        assertEquals(command,slashCommandText("\u0004FF0000\u000f"+command))
        assertNull(slashCommandText("texto /notice Alice"))
        assertNull(slashCommandText("\u000304hola"))
    }
    @Test fun existingTokenStyleIsRemovedButUserWrittenBodyColorIsRetained() {
        val draft="/notice \u000304Al\u000f mensaje \u000309verde"
        val cursor=draft.indexOf(" mensaje")
        assertEquals("/notice Alice mensaje \u000309verde",completeNickToken(draft,nickToken(draft,cursor)!!,"@Alice",decorated).first)
    }
    @Test fun ordinaryMessagesAndEscapedSlashKeepCustomNickStyle() {
        for (draft in listOf("Hola Al","//say Al")) {
            val result=advanceNickCompletion(draft,draft.length,listOf("Alice"),null,style=decorated)!!
            assertTrue(result.text.contains("\u000304"))
            assertTrue(stripIrcFormatting(result.text).contains("[Alice] 💜"))
        }
    }
}
