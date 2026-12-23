package com.romshop.thorstore.catalog

import android.content.Context
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Loads the bundled catalog (assets/catalog.json).
 * Phase 2 will add remote catalog updates + a generated full catalog.
 */
object CatalogRepository {

    fun load(context: Context): Catalog {
        val json = context.assets.open("catalog.json").bufferedReader().use { it.readText() }
        val root = JSONObject(JSONTokener(json))
        val systemArray = root.getJSONArray("systems")
        val systems = (0 until systemArray.length()).map { i ->
            val o = systemArray.getJSONObject(i)
            val gameArray = o.optJSONArray("games")
            val games = if (gameArray == null) emptyList() else (0 until gameArray.length()).map { j ->
                val g = gameArray.getJSONObject(j)
                GameEntry(
                    id = g.getString("id"),
                    title = g.getString("title"),
                    fileName = g.getString("fileName"),
                    sourceUrl = g.getString("sourceUrl"),
                    sizeBytes = g.getLong("sizeBytes"),
                    region = g.optString("region", ""),
                )
            }
            SystemEntry(
                id = o.getString("id"),
                name = o.getString("name"),
                folder = o.getString("folder"),
                games = games,
            )
        }
        return Catalog(
            version = root.optInt("version", 1),
            updatedAt = root.optString("updatedAt", ""),
            systems = systems,
        )
    }
}
