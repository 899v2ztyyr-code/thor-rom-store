package com.romshop.thorstore.catalog

import android.content.Context
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Loads the catalog, preferring a newer downloaded copy over the one bundled
 * in the APK. The app ships a snapshot; refreshing pulls the generated
 * catalog.json from the project's GitHub repo so the library can grow
 * without shipping a new APK.
 */
object CatalogRepository {

    private const val CACHE_FILE = "catalog.json"
    private const val PREFS = "thor_rom_store"
    private const val KEY_REMOTE_VERSION = "catalog_remote_version"

    val remoteCatalogUrl =
        "https://raw.githubusercontent.com/899v2ztyyr-code/thor-rom-store/main/"
            .plus("app/src/main/assets/catalog.json")

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun cacheFile(context: Context): File =
        File(context.filesDir, CACHE_FILE)

    fun load(context: Context): Catalog {
        val cached = cacheFile(context)
        if (cached.exists() && cached.length() > 0) {
            val parsed = runCatching { parse(cached.readText()) }.getOrNull()
            if (parsed != null) return parsed
        }
        val bundled = context.assets.open("catalog.json").bufferedReader().use { it.readText() }
        return parse(bundled) ?: throw IllegalStateException("bundled catalog failed to parse")
    }

    /**
     * Downloads the newest catalog from GitHub. Returns the refreshed catalog
     * when it is newer than what is installed locally, otherwise the current one.
     */
    fun refresh(context: Context): Catalog {
        val current = load(context)
        return try {
            val request = okhttp3.Request.Builder().url(remoteCatalogUrl).build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return current
                val body = resp.body ?: return current
                val json = body.string()
                val remote = parse(json) ?: return current
                if (remote.version > current.version ||
                    (remote.version == current.version && remote.updatedAt > current.updatedAt)
                ) {
                    cacheFile(context).writeText(json)
                    remote
                } else {
                    current
                }
            }
        } catch (t: Throwable) {
            current
        }
    }

    fun lastChecked(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_REMOTE_VERSION, 0L)

    fun markChecked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(KEY_REMOTE_VERSION, System.currentTimeMillis())
            .apply()
    }

    private fun parse(json: String): Catalog? = runCatching {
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
                source = o.optString("source", ""),
                note = o.optString("note", ""),
                gameCount = o.optInt("gameCount", games.size),
                totalBytes = o.optLong("totalBytes", 0L),
                games = games,
            )
        }
        val comingArray = root.optJSONArray("comingSoon")
        val comingSoon = if (comingArray == null) emptyList() else (0 until comingArray.length()).map { i ->
            val c = comingArray.getJSONObject(i)
            ComingSoonEntry(
                id = c.getString("id"),
                name = c.getString("name"),
                folder = c.getString("folder"),
                note = c.optString("note", ""),
            )
        }
        Catalog(
            version = root.optInt("version", 1),
            updatedAt = root.optString("updatedAt", ""),
            systems = systems,
            comingSoon = comingSoon,
        )
    }.getOrNull()
}
