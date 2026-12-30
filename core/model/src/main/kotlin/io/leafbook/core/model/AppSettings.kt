package io.leafbook.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class BookSortField {
    LAST_READ,
    ADDED,
    TITLE,
    AUTHOR,
    PROGRESS,
}

@Serializable
data class BookSort(
    val field: BookSortField = BookSortField.LAST_READ,
    val ascending: Boolean = false,
)

/** App-wide (non-reader) preferences. Stored as JSON in DataStore. */
@Serializable
data class AppSettings(
    /** How many books the reader named for a row; it is what the shelf uses when [shelfAutoColumns] is off. */
    val gridColumns: Int = 3,
    /**
     * Whether the shelf decides for itself how many books stand in a row. It does so unless the
     * reader has named a number.
     */
    val shelfAutoColumns: Boolean = true,
    val sort: BookSort = BookSort(),
    /**
     * The shelf as the reader has arranged it by hand: the books in the order they were put
     * down, by their ids. It is empty while the shelf is sorted by [sort] instead.
     *
     * The arrangement is this device's own: it is not carried to the other device, because the
     * books there have other ids.
     */
    val shelfOrder: List<Long> = emptyList(),
    /** Daily reading goal in minutes; `0` disables the goal. */
    val dailyGoalMinutes: Int = 30,
    val lastOpenedBookId: Long = 0,
    val autoSyncEnabled: Boolean = false,
    val selectedGroupId: Long = 0,
    /**
     * Whether the phone serves the web reader to the other devices in the network.
     *
     * This is this device's own business: the web reader is served by the phone, and the phone
     * that serves it is the one that is asked to do so.
     */
    val webServerEnabled: Boolean = false,
    /**
     * When these settings were last changed, in epoch milliseconds. Sync uses it to tell which
     * device's settings are newer; the settings store maintains it, nothing else writes it.
     */
    val savedAt: Long = 0,
)
