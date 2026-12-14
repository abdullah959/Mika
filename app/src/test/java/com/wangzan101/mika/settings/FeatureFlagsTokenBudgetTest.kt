package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.usage.TokenBudgetLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeatureFlagsTokenBudgetTest {
    private fun flags() = FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs())

    @Test fun defaultsToUnlimitedAndCanBeCleared() {
        val f = flags()
        assertNull(f.taskTokenBudget())
        f.setTaskTokenBudget(500_000)
        assertEquals(500_000L, f.taskTokenBudget())
        f.setTaskTokenBudget(null)
        assertNull(f.taskTokenBudget())
    }

    @Test fun acceptsBothBoundsAndRejectsValuesOutsideThem() {
        val f = flags()
        f.setTaskTokenBudget(TokenBudgetLimits.MIN)
        assertEquals(TokenBudgetLimits.MIN, f.taskTokenBudget())
        f.setTaskTokenBudget(TokenBudgetLimits.MAX)
        assertEquals(TokenBudgetLimits.MAX, f.taskTokenBudget())
        for (invalid in listOf(-1L, 0L, TokenBudgetLimits.MIN - 1, TokenBudgetLimits.MAX + 1)) {
            f.setTaskTokenBudget(invalid)
            assertNull("非法值按不限制处理: $invalid", f.taskTokenBudget())
        }
    }

    /** 主动能力每日上限由 Mika 定:200,000;以前存过别的值也按默认。 */
    @Test fun proactiveDailyBudgetIsFixedAt200k() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        prefs.edit().putLong("proactive_daily_token_budget", 50_000L).commit()
        assertEquals(200_000L, FeatureFlags(prefs).proactiveDailyTokenBudget())
    }
}
