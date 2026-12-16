package com.wangzan101.mika.chat.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinkingPillTest {

    private fun model(
        available: Boolean = true,
        effort: String? = null,
        efforts: List<String> = emptyList(),
    ) = MainModelUi(available = available, effort = effort, efforts = efforts)

    @Test fun shownWhenSurfaceOptsInAndModelOffersEfforts() {
        assertTrue(thinkingPillVisible(true, model(efforts = listOf("low", "medium", "xhigh"))))
        assertTrue(thinkingPillVisible(true, model(effort = "low", efforts = listOf("low", "medium", "xhigh"))))
    }

    @Test fun hiddenWhenSurfaceDoesNotOptIn() {
        assertFalse(thinkingPillVisible(false, model(efforts = listOf("low"))))
    }

    @Test fun hiddenWithoutAvailableModelOrAnyEffort() {
        assertFalse(thinkingPillVisible(true, model(available = false, efforts = listOf("low"))))
        assertFalse(thinkingPillVisible(true, model()))
        assertFalse(thinkingPillVisible(true, MainModelUi()))
    }

    @Test fun savedEffortStaysClearableWhenModelListsNone() {
        // Same rule as the "+" sheet row: a stale saved level must remain reachable to reset.
        assertTrue(thinkingPillVisible(true, model(effort = "high")))
    }
}
