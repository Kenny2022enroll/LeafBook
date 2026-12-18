package io.leafbook.core.data

import io.leafbook.core.model.ProFeature

/**
 * Which build this is, and what that means for what costs money.
 *
 * The licence (AGPL) lets anyone build the app from the source and do everything with it, and
 * this build does: every feature is free here. The one exception is the build the project itself
 * puts in an app store, where the services it has to pay for – hosted sync and hosted AI – are
 * sold as Pro. Nothing in the code depends on this flag beyond the answer `EntitlementGate` gives.
 */
object Edition {
    /** True only in the build the project publishes to app stores. */
    const val OFFICIAL_STORE_BUILD = false

    /** Features nobody has to buy in this build. */
    val freeFeatures: Set<ProFeature> = if (OFFICIAL_STORE_BUILD) emptySet() else ProFeature.entries.toSet()
}
