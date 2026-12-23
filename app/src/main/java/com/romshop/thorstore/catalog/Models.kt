package com.romshop.thorstore.catalog

data class GameEntry(
    val id: String,
    val title: String,
    val fileName: String,
    val sourceUrl: String,
    val sizeBytes: Long,
    val region: String = "",
)

data class SystemEntry(
    val id: String,
    val name: String,
    val folder: String,
    val source: String = "",
    val note: String = "",
    val gameCount: Int = 0,
    val totalBytes: Long = 0,
    val games: List<GameEntry> = emptyList(),
)

/** A system that is shown in the grid but has no downloadable catalog yet. */
data class ComingSoonEntry(
    val id: String,
    val name: String,
    val folder: String,
    val note: String = "",
)

data class Catalog(
    val version: Int,
    val updatedAt: String,
    val systems: List<SystemEntry>,
    val comingSoon: List<ComingSoonEntry> = emptyList(),
)
