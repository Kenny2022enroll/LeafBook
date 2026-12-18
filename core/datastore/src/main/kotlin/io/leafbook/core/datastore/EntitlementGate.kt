package io.leafbook.core.datastore

import io.leafbook.core.common.time.AppClock
import io.leafbook.core.common.time.SystemAppClock
import io.leafbook.core.model.Entitlement
import io.leafbook.core.model.ProFeature
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The one place that decides whether a [ProFeature] needs a purchase.
 *
 * [freeFeatures] comes from the build: a build made from the source tree passes every feature, so
 * that anyone compiling the app – as the licence entitles them to – gets all of it. Only the
 * official store build leaves the hosted services out and asks for Pro before using them.
 */
class EntitlementGate(
    private val entitlements: Flow<Entitlement>,
    freeFeatures: Set<ProFeature>,
    private val clock: AppClock = SystemAppClock,
) {
    /** Features this build never asks a purchase for. */
    val freeFeatures: Set<ProFeature> = freeFeatures

    /** Features that would be added by a purchase in this build; empty when everything is free. */
    val paidFeatures: Set<ProFeature> get() = ProFeature.entries.toSet() - freeFeatures

    /** Whether a purchase would change anything for this user. */
    val sellsAnything: Boolean get() = paidFeatures.isNotEmpty()

    val isPro: Flow<Boolean> = entitlements.map { it.isPro(clock.now()) }.distinctUntilChanged()

    fun isUnlocked(feature: ProFeature): Flow<Boolean> =
        if (feature in freeFeatures) flowOf(true) else isPro

    /** The same answer for a value already in hand, for use outside a coroutine. */
    fun isUnlocked(feature: ProFeature, entitlement: Entitlement): Boolean =
        feature in freeFeatures || entitlement.isPro(clock.now())
}
