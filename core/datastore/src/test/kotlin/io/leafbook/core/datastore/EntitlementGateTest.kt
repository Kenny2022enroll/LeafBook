package io.leafbook.core.datastore

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.model.Entitlement
import io.leafbook.core.model.EntitlementTier
import io.leafbook.core.model.ProFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemorySettingsStoreTest {
    @Test
    fun updatesChangeWhatTheFlowsEmit() = runBlocking {
        val store = MemorySettingsStore()

        store.updateSettings { it.copy(dailyGoalMinutes = 15) }
        store.updateReaderConfig { it.copy(fontSize = 20f) }
        store.updateTtsConfig { it.copy(rate = 0.5f) }
        store.updateEntitlement { Entitlement(EntitlementTier.PRO, expiresAt = 99L) }

        assertEquals(15, store.settings.first().dailyGoalMinutes)
        assertEquals(20f, store.readerConfig.first().fontSize)
        assertEquals(0.5f, store.ttsConfig.first().rate)
        assertEquals(EntitlementTier.PRO, store.entitlement.first().tier)
    }

    @Test
    fun concurrentUpdatesDoNotOverwriteEachOther() = runBlocking {
        val store = MemorySettingsStore()

        val jobs = (1..100).map {
            launch(kotlinx.coroutines.Dispatchers.Default) { store.updateSettings { s -> s.copy(dailyGoalMinutes = s.dailyGoalMinutes + 1) } }
        }
        jobs.forEach { it.join() }

        assertEquals(130, store.settings.first().dailyGoalMinutes)
    }
}

class EntitlementGateTest {
    private val entitlement = MutableStateFlow(Entitlement())
    private val now = 1_000_000L
    private val clock = AppClock { now }

    @Test
    fun aSourceBuildUnlocksEverything() = runBlocking {
        val gate = EntitlementGate(entitlement, ProFeature.entries.toSet(), clock)

        assertTrue(gate.freeFeatures.containsAll(ProFeature.entries))
        assertTrue(gate.paidFeatures.isEmpty())
        assertFalse(gate.sellsAnything)
        assertTrue(ProFeature.entries.all { gate.isUnlocked(it, entitlement.value) })
        assertTrue(ProFeature.entries.all { gate.isUnlocked(it).first() })
    }

    @Test
    fun aStoreBuildAsksForProOnlyForHostedServices() = runBlocking {
        val gate = EntitlementGate(entitlement, emptySet(), clock)

        assertFalse(gate.isUnlocked(ProFeature.CLOUD_SYNC).first())
        assertFalse(gate.isUnlocked(ProFeature.HOSTED_AI).first())
        assertFalse(gate.isPro.first())
        assertTrue(gate.sellsAnything)
    }

    @Test
    fun purchasesUnlockThePaidFeatures() = runBlocking {
        val gate = EntitlementGate(entitlement, emptySet(), clock)

        entitlement.value = Entitlement(EntitlementTier.PRO, expiresAt = now + 1)
        assertTrue(gate.isPro.first())
        assertTrue(gate.isUnlocked(ProFeature.CLOUD_SYNC).first())

        entitlement.value = Entitlement(EntitlementTier.PRO, expiresAt = now)
        assertFalse(gate.isPro.first(), "a subscription that ran out today counts as lapsed")

        entitlement.value = Entitlement(EntitlementTier.LIFETIME)
        assertTrue(gate.isUnlocked(ProFeature.HOSTED_AI, entitlement.value))
    }

    @Test
    fun featuresListedAsFreeNeedNoPurchase() = runBlocking {
        val gate = EntitlementGate(entitlement, setOf(ProFeature.PREMIUM_THEMES), clock)

        assertTrue(gate.isUnlocked(ProFeature.PREMIUM_THEMES).first())
        assertFalse(gate.isUnlocked(ProFeature.CLOUD_SYNC).first())
        assertEquals(setOf(ProFeature.CLOUD_SYNC, ProFeature.HOSTED_AI), gate.paidFeatures)
    }
}
