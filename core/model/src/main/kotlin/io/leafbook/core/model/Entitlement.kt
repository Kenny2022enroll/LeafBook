package io.leafbook.core.model

import kotlinx.serialization.Serializable

/**
 * What the user has bought, if anything. Whether a feature needs a purchase at all is the app's
 * decision (see `EntitlementGate`): a build made from this source unlocks everything, the store
 * build asks for Pro before it uses LeafBook's hosted services.
 */
@Serializable
data class Entitlement(
    val tier: EntitlementTier = EntitlementTier.FREE,
    /** Epoch milliseconds at which a subscription runs out; `0` for the free and lifetime tiers. */
    val expiresAt: Long = 0,
    /** Store order the purchase came from, for restores and support. */
    val orderId: String = "",
) {
    /** Whether the tier is active at [now] (epoch milliseconds); a lapsed subscription counts as free. */
    fun isPro(now: Long): Boolean = when (tier) {
        EntitlementTier.FREE -> false
        EntitlementTier.LIFETIME -> true
        EntitlementTier.PRO -> expiresAt <= 0 || now < expiresAt
    }

    companion object {
        val FREE = Entitlement()
    }
}
