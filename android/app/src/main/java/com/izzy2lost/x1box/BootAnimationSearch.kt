package com.izzy2lost.x1box

import android.net.Uri
import org.jsoup.Jsoup

internal data class BootAnimationSearchResult(
  val title: String,
  val url: String,
  val source: String,
  val extension: String,
)

internal object BootAnimationSearch {
  private val allowed = setOf("mp4", "xmv")
  private val blocked = setOf("youtube.com", "youtu.be", "vimeo.com", "tiktok.com")

  fun search(query: String): List<BootAnimationSearchResult> {
    val input = query.trim()
    if (input.startsWith("https://", true)) {
      return direct(input)?.let(::listOf) ?: emptyList()
    }
    val terms = input.ifBlank { "Xbox Cerbios boot animation" }
    val q = "$terms (filetype:mp4 OR filetype:xmv) -site:youtube.com -site:youtu.be -site:vimeo.com -site:tiktok.com"
    val doc = Jsoup.connect("https://html.duckduckgo.com/html/")
      .data("q", q)
      .userAgent("Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
      .timeout(20000)
      .get()
    return doc.select(".result").mapNotNull { result ->
      val link = result.selectFirst(".result__a") ?: return@mapNotNull null
      val raw = link.attr("href")
      val resolved = runCatching {
        val parsed = Uri.parse(raw)
        parsed.getQueryParameter("uddg") ?: raw
      }.getOrDefault(raw)
      direct(resolved)?.copy(title = link.text().trim().ifBlank { "Xbox animation file" })
    }.distinctBy { it.url }.take(20)
  }

  private fun direct(raw: String): BootAnimationSearchResult? {
    if (!raw.startsWith("https://", true)) return null
    val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
    val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
    if (blocked.any { host == it || host.endsWith(".$it") }) return null
    val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase() ?: return null
    if (extension !in allowed) return null
    return BootAnimationSearchResult(
      title = uri.lastPathSegment ?: "xbox-boot-animation.$extension",
      url = raw,
      source = host,
      extension = extension,
    )
  }
}
