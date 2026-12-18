package io.leafbook.core.model

import kotlinx.serialization.Serializable

@Serializable
data class BookGroup(
    val id: Long,
    val name: String,
    val sortOrder: Int = 0,
    val createdAt: Long = 0,
)
