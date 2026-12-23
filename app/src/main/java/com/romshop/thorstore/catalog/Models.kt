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
    val games: List<GameEntry> = emptyList(),
)

data class Catalog(
    val version: Int,
    val updatedAt: String,
    val systems: List<SystemEntry>,
)
