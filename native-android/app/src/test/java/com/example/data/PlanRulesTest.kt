package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanRulesTest {
    @Test fun plansAndLimits() {
        assertEquals(25, Plan.FREE.deviceLimit)
        assertEquals(150, Plan.STARTER.deviceLimit)
        assertNull(Plan.PRO.deviceLimit)
        assertEquals(listOf("trackora_starter", "trackora_pro"), Plan.paid.map { it.productId })
    }

    @Test fun bestActiveSubscriptionWins() {
        assertEquals(Plan.FREE, PlanRules.planFor(emptyList()))
        assertEquals(Plan.FREE, PlanRules.planFor(listOf("something_else")))
        assertEquals(Plan.STARTER, PlanRules.planFor(listOf("trackora_starter")))
        assertEquals(Plan.PRO, PlanRules.planFor(listOf("trackora_starter", "trackora_pro")))
    }

    @Test fun addingStopsExactlyAtTheLimit() {
        assertTrue(PlanRules.canAdd(Plan.FREE, 24))
        assertFalse(PlanRules.canAdd(Plan.FREE, 25))
        assertFalse(PlanRules.canAdd(Plan.FREE, 20, adding = 6))
        assertTrue(PlanRules.canAdd(Plan.STARTER, 149))
        assertFalse(PlanRules.canAdd(Plan.STARTER, 150))
        assertTrue(PlanRules.canAdd(Plan.PRO, 100_000, adding = 2_000))
        assertEquals(5, PlanRules.remaining(Plan.FREE, 20))
        assertEquals(0, PlanRules.remaining(Plan.FREE, 40))
        assertNull(PlanRules.remaining(Plan.PRO, 40))
    }
}
