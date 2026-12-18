package io.leafbook.feature.onboarding

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What opens over the shelf depends on whether the reader is new, has updated, or has already
 * seen everything this version has to say.
 */
class FirstRunGateTest {
    @Test
    fun aFreshInstallIsIntroducedToTheApp() {
        assertEquals(FirstRunPage.WELCOME, FirstRunGate.page(seenVersionCode = 0, currentVersionCode = 2, hasBooks = false))
    }

    @Test
    fun aReaderWhoUpdatedIsToldWhatChanged() {
        assertEquals(FirstRunPage.WHATS_NEW, FirstRunGate.page(seenVersionCode = 1, currentVersionCode = 2, hasBooks = false))
    }

    @Test
    fun aReaderFromBeforeThesePagesIsNotIntroducedToReading() {
        assertEquals(FirstRunPage.WHATS_NEW, FirstRunGate.page(seenVersionCode = 0, currentVersionCode = 2, hasBooks = true))
    }

    @Test
    fun nothingOpensTwice() {
        assertNull(FirstRunGate.page(seenVersionCode = 2, currentVersionCode = 2, hasBooks = false))
        // A build with a number the notes do not know cannot say what changed.
        assertNull(FirstRunGate.page(seenVersionCode = 2, currentVersionCode = 99, hasBooks = true))
    }

    @Test
    fun theChangesAreTheVersionsSinceTheOneSeenLast() {
        val changes = FirstRunGate.changesFor(FirstRunPage.WHATS_NEW, seenVersionCode = 1, currentVersionCode = 2)

        assertEquals(listOf("0.2.0"), changes.map { it.versionName })
    }

    @Test
    fun aReaderFromBeforeThesePagesSeesOnlyTheNewestChanges() {
        val changes = FirstRunGate.changesFor(FirstRunPage.WHATS_NEW, seenVersionCode = 0, currentVersionCode = 2)

        assertEquals(listOf("0.2.0"), changes.map { it.versionName })
    }

    @Test
    fun theIntroductionHasNoChangesToShow() {
        assertEquals(emptyList<Release>(), FirstRunGate.changesFor(FirstRunPage.WELCOME, seenVersionCode = 0, currentVersionCode = 2))
    }

    @Test
    fun everyReleaseHasSomethingToSay() {
        ReleaseNotes.releases.forEach { release ->
            assertTrue(release.sections.isNotEmpty())
            release.sections.forEach { section -> assertTrue(section.items.isNotEmpty()) }
        }
    }

    @Test
    fun releasesAreNewestFirst() {
        val codes = ReleaseNotes.releases.map { it.versionCode }
        assertEquals(codes.sortedDescending(), codes)
    }
}
