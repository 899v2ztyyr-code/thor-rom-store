package com.romshop.thorstore.hshop

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** One title as listed on hShop (search results, category pages). */
data class HsTitle(
    val id: String,
    val name: String,
    val category: String = "",
    val region: String = "",
    val sizeText: String = "",
    val sizeBytes: Long = 0,
    val platform: String = "",
    val productCode: String = "",
    val titleId: String = "",
    val version: String = "",
    val contentType: String = "",
)

/** A subcategory card on a category page (e.g. "North America" under Games). */
data class HsSubcategory(
    val slug: String,
    val name: String,
    val description: String = "",
    val sizeText: String = "",
    val titleCount: Int = 0,
)

/** Links extracted from the Turnstile-gated download widget. */
data class HsWidgetLinks(
    val direct: String? = null,
    val installer: String? = null,
)

/**
 * Client for hShop's server-rendered website.
 *
 * hShop has no public JSON API for third parties (the on-device 3hs client
 * uses rotated private credentials), so everything here is scraped from the
 * stable server-rendered HTML: search results, category/subcategory pages
 * and the captcha-gated download widget. This is the same approach the
 * current desktop clients (GlassShop, hgrab) use.
 */
object HsShopApi {

    const val BASE = "https://hshop.erista.me"

    /** Categories that are useful to browse; the rest (themes, videos...) are noise. */
    val BROWSE_CATEGORIES = listOf("games", "updates", "dlc")

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private fun get(url: String): String {
        val request = okhttp3.Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) ThorROMStore")
            .build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("hShop HTTP " + resp.code)
            return resp.body?.string() ?: throw IllegalStateException("empty hShop response")
        }
    }

    private fun enc(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Full-text search across hShop. Excludes noisy categories by default. */
    fun search(query: String, count: Int = 25, offset: Int = 0): List<HsTitle> {
        val exclusions = "videos.*,themes.*,virtual-console.*,dsiware.*,extras.*"
        val url = BASE + "/search/results?q=" + enc(query) +
            "&e=" + enc(exclusions) + "&count=$count&offset=$offset"
        return parseTitleEntries(get(url))
    }

    /** Subcategory cards on a category page (regions, demos, ...). */
    fun subcategories(category: String = "games"): List<HsSubcategory> =
        parseSubcategoryEntries(get("$BASE/c/$category"), category)

    /** Titles inside a subcategory, e.g. games/north-america. */
    fun titlesIn(category: String, subcategory: String, count: Int = 25, offset: Int = 0): List<HsTitle> {
        val url = "$BASE/c/$category/s/$subcategory?count=$count&offset=$offset"
        return parseTitleEntries(get(url))
    }

    fun iconUrl(id: String): String = "$BASE/api/title/$id/icon"
    fun titleUrl(id: String): String = "$BASE/t/$id"

    /**
     * Parses the anchor links out of the download-widget HTML that
     * /t/{id}/download-widget?captcha_token=... returns.
     */
    fun parseWidgetLinks(widgetHtml: String): HsWidgetLinks {
        var direct: String? = null
        var installer: String? = null
        val anchors = Regex("""<a\b[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(widgetHtml)
        for (a in anchors) {
            val href = unescape(a.groupValues[1]).trim()
            val label = stripTags(a.groupValues[2]).lowercase()
            if (href.isEmpty()) continue
            val isFile = href.substringAfterLast('.').lowercase() in setOf("cia", "7z", "zip", "cxi")
            if (direct == null && (label.contains("direct") || (isFile && installer == null))) {
                direct = href
            }
            if (installer == null && label.contains("install") && isFile) {
                installer = href
            }
        }
        return HsWidgetLinks(direct = direct, installer = installer)
    }

    // ---------- HTML parsing ----------

    /** Splits a page into <a href="/t/ID" ...> blocks and parses each title. */
    internal fun parseTitleEntries(html: String): List<HsTitle> {
        val out = mutableListOf<HsTitle>()
        val linkRe = Regex("""<a\s+href="/t/(\d+)""")
        val matches = linkRe.findAll(html).toList()
        for (idx in matches.indices) {
            val id = matches[idx].groupValues[1]
            // body runs from just after this anchor's opening tag to the next anchor
            val start = matches[idx].range.last + 1
            val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else html.length
            val body = html.substring(start, end)
            val name = Regex("""<h3[^>]*class="[^"]*nospace[^"]*"[^>]*>(.*?)</h3>""")
                .find(body)?.groupValues?.let { unescape(it[1]).trim() } ?: ""
            if (name.isNotEmpty()) {
                var category = ""
                var region = ""
                val catMatch = Regex("""content in\s*<span[^>]*>(.*?)</span>\s*(?:➔|→|&→;|&#➔;|>>)?\s*<span[^>]*>(.*?)</span>""")
                    .find(body)
                if (catMatch != null) {
                    category = unescape(catMatch.groupValues[1]).trim()
                    region = unescape(catMatch.groupValues[2]).trim()
                }
                val meta = parseMeta(body)
                val sizeText = meta["Size"].orEmpty()
                out.add(
                    HsTitle(
                        id = id,
                        name = name,
                        category = category,
                        region = region,
                        sizeText = sizeText,
                        sizeBytes = sizeToBytes(sizeText),
                        platform = meta["Platform"].orEmpty(),
                        productCode = meta["Product Code"].orEmpty(),
                        titleId = meta["Title ID"].orEmpty(),
                        version = meta["Version"].orEmpty(),
                        contentType = meta["Content Type"].orEmpty(),
                    )
                )
            }
        }
        return out
    }

    /** Splits a category page into subcategory cards (/c/{cat}/s/{slug}). */
    internal fun parseSubcategoryEntries(html: String, category: String): List<HsSubcategory> {
        val out = mutableListOf<HsSubcategory>()
        val linkRe = Regex("""<a\s+href="/c/$category/s/([a-z0-9\-]+)""")
        val matches = linkRe.findAll(html).toList()
        for (idx in matches.indices) {
            val slug = matches[idx].groupValues[1]
            val start = matches[idx].range.last + 1
            val end = if (idx + 1 < matches.size) matches[idx + 1].range.first else html.length
            val body = html.substring(start, end)
            val name = Regex("""<h3[^>]*>(.*?)</h3>""").find(body)
                ?.let { unescape(it.groupValues[1]).trim() } ?: slug
            val desc = Regex("""<h4[^>]*>(.*?)</h4>""")
                .find(body)?.let { stripTags(unescape(it.groupValues[1])).trim() } ?: ""
            val meta = parseMeta(body)
            val count = meta["Titles"]?.trim()?.toIntOrNull() ?: 0
            out.add(
                HsSubcategory(
                    slug = slug,
                    name = name,
                    description = desc,
                    sizeText = meta["Size"].orEmpty(),
                    titleCount = count,
                )
            )
        }
        return out
    }

    /**
     * Extracts the meta key/value pairs from a list-entry card. Each
     * <div class="meta-content..."> holds one or more <span> values followed
     * by a label span; we map label -> first bold value.
     */
    private fun parseMeta(body: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val divs = Regex("""<div class="meta-content.*?</div>""", setOf(RegexOption.DOT_MATCHES_ALL))
            .findAll(body)
        for (d in divs) {
            val spans = Regex("""<span[^>]*>(.*?)</span>""").findAll(d.value).map { it.groupValues[1] }.toList()
            if (spans.size < 2) continue
            val key = unescape(spans.last()).trim()
            val value = unescape(spans.first()).trim()
            if (key.isNotEmpty() && value.isNotEmpty()) out[key] = value
        }
        return out
    }

    internal fun stripTags(s: String): String = s.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()

    /** Decodes the numeric/named entities hShop pages use (names are heavily entity-encoded). */
    internal fun unescape(s: String): String {
        var out = s
        // numeric entities: &#NNN; and &#xHHHH;
        out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
        }
        out = Regex("&#(\\d+);").replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
        }
        out = out.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        return out
    }

    /** "632.78 MiB" -> bytes. Handles KiB/MiB/GiB/TiB and KB/MB/GB variants. */
    internal fun sizeToBytes(text: String): Long {
        val m = Regex("""([\d.,]+)\s*(KiB|MiB|GiB|TiB|KB|MB|GB|TB|\s?B)""", RegexOption.IGNORE_CASE).find(text)
            ?: return 0
        val num = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return 0
        val unit = m.groupValues[2].uppercase().trim()
        val mult = when (unit) {
            "B" -> 1L
            "KIB", "KB" -> 1024L
            "MIB", "MB" -> 1024L * 1024
            "GIB", "GB" -> 1024L * 1024 * 1024
            "TIB", "TB" -> 1024L * 1024 * 1024 * 1024
            else -> return 0
        }
        return (num * mult).toLong()
    }
}
