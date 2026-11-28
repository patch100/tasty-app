package dev.tasty.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup

data class LinkPreview(
    val url: String,
    val title: String?,
    val description: String?,
    val imageUrl: String?,
)

/** Pulls OpenGraph / Twitter card metadata so a bare URL share still gets a picture. */
object LinkPreviewer {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"

    suspend fun fetch(url: String): LinkPreview? = withContext(Dispatchers.IO) {
        runCatching {
            val doc = Jsoup.connect(url).userAgent(UA).timeout(10_000).followRedirects(true).get()
            fun meta(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
                doc.selectFirst("meta[property=$key], meta[name=$key]")?.attr("content")?.takeIf { it.isNotBlank() }
            }
            val image = meta("og:image:secure_url", "og:image", "twitter:image", "twitter:image:src")
                ?: doc.selectFirst("link[rel=image_src]")?.attr("href")
            LinkPreview(
                url = url,
                title = meta("og:title", "twitter:title") ?: doc.title().takeIf { it.isNotBlank() },
                description = meta("og:description", "twitter:description", "description"),
                imageUrl = image?.let { doc.location().let { base -> resolve(base, it) } },
            )
        }.getOrNull()
    }

    suspend fun download(url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            Jsoup.connect(url).userAgent(UA).ignoreContentType(true).maxBodySize(15 * 1024 * 1024)
                .timeout(15_000).execute().bodyAsBytes()
        }.getOrNull()
    }

    private fun resolve(base: String, href: String): String =
        runCatching { java.net.URL(java.net.URL(base), href).toString() }.getOrDefault(href)
}

object Urls {
    private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    fun firstUrl(text: CharSequence?): String? =
        text?.let { URL_REGEX.find(it)?.value?.trimEnd('.', ',', ')', ']', '!', '?') }

    /** Used to merge the same link saved on two phones into one card. */
    fun normalize(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val u = java.net.URI(url.trim())
            val host = (u.host ?: return url.lowercase()).lowercase().removePrefix("www.").removePrefix("m.")
            val path = (u.path ?: "").trimEnd('/')
            val query = u.query?.split('&')
                ?.filterNot { it.startsWith("utm_") || it.startsWith("fbclid") || it.startsWith("gclid") || it.startsWith("si=") }
                ?.sorted()?.joinToString("&")?.takeIf { it.isNotEmpty() }
            host + path + (query?.let { "?$it" } ?: "")
        }.getOrDefault(url.lowercase())
    }

    fun domain(url: String?): String? =
        runCatching { java.net.URI(url!!).host?.removePrefix("www.") }.getOrNull()
}
