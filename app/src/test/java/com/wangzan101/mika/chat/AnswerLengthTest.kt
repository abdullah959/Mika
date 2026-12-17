package com.wangzan101.mika.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerLengthTest {

    @Test fun parseRoundTripsStorageValues() {
        for (length in AnswerLength.entries) {
            assertEquals(length, AnswerLength.parse(length.storageValue))
        }
        assertEquals(AnswerLength.SHORT, AnswerLength.parse(" SHORT "))
    }

    @Test fun parseFallsBackToMedium() {
        assertEquals(AnswerLength.MEDIUM, AnswerLength.parse(null))
        assertEquals(AnswerLength.MEDIUM, AnswerLength.parse(""))
        assertEquals(AnswerLength.MEDIUM, AnswerLength.parse("huge"))
    }

    @Test fun perChatChoiceWinsOverGlobalDefault() {
        assertEquals(AnswerLength.LONG, AnswerLength.resolve("long", "short"))
        assertEquals(AnswerLength.SHORT, AnswerLength.resolve(null, "short"))
        assertEquals(AnswerLength.MEDIUM, AnswerLength.resolve(null, null))
        // A corrupt per-chat value still wins over the global one, but parses to the default.
        assertEquals(AnswerLength.MEDIUM, AnswerLength.resolve("bogus", "long"))
    }

    @Test fun storeKeysAreStableAndScoped() {
        assertEquals("global_default", AnswerLengthStore.GLOBAL_KEY)
        assertEquals("chat:abc-123", AnswerLengthStore.chatKey("abc-123"))
    }

    @Test fun budgetsIncreaseWithLength() {
        assertTrue(AnswerLength.SHORT.maxAnswerWords < AnswerLength.MEDIUM.maxAnswerWords)
        assertTrue(AnswerLength.MEDIUM.maxAnswerWords < AnswerLength.LONG.maxAnswerWords)
        assertTrue(AnswerLength.SHORT.maxAnswerWords <= 100)
    }

    @Test fun directivesStateBudgetSelfCheckAndWorkScope() {
        for (length in AnswerLength.entries) {
            val directive = length.directive()
            assertTrue(directive, directive.contains(length.maxAnswerWords.toString()))
            assertTrue(directive, directive.contains("Self-check"))
            // Length must never shrink the actual work, only the writing.
            assertTrue(directive, directive.contains("never how much work you do"))
        }
        assertTrue(AnswerLength.SHORT.directive().contains("No preamble"))
        assertTrue(AnswerLength.LONG.directive().contains("not a wall of text"))
        assertTrue(AnswerLength.LONG.directive().contains("headed sections"))
    }

    @Test fun directivesContainNoChinese() {
        val cjk = Regex("[\\u4e00-\\u9fff]")
        for (length in AnswerLength.entries) {
            assertFalse(length.directive(), cjk.containsMatchIn(length.directive()))
        }
    }

    @Test fun withDirectiveAppendsWithoutTouchingBase() {
        val base = "You are Nusa."
        val combined = AnswerLength.withDirective(base, AnswerLength.SHORT)
        assertTrue(combined.startsWith(base))
        assertTrue(combined.contains(AnswerLength.SHORT.directive()))
        assertEquals(AnswerLength.LONG.directive(), AnswerLength.withDirective("", AnswerLength.LONG))
    }
}
