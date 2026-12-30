package io.leafbook.core.sync

/** What one sync did. [errors] names the files that could not be read or written, without stopping the rest. */
data class SyncOutcome(
    val uploadedProgress: Int = 0,
    val downloadedProgress: Int = 0,
    val mergedMarks: Int = 0,
    val settingsPulled: Boolean = false,
    val settingsPushed: Boolean = false,
    val uploadedBooks: Int = 0,
    val downloadedBooks: Int = 0,
    /** Books whose place on the shelf was sent to the other device. */
    val archivedPushed: Int = 0,
    /** Books whose place on the shelf was taken from the other device. */
    val archivedPulled: Int = 0,
    val errors: List<String> = emptyList(),
) {
    val changedAnything: Boolean
        get() = uploadedProgress + downloadedProgress + mergedMarks + uploadedBooks + downloadedBooks +
            archivedPushed + archivedPulled > 0 || settingsPulled || settingsPushed
}

/** Sync status, observed by the settings screen without interrupting the reader. */
sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Synced(val at: Long) : SyncStatus
    data class Cooldown(val until: Long, val reason: String) : SyncStatus
    data class Error(val message: String) : SyncStatus
}
