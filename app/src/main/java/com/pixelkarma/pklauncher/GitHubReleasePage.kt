package com.pixelkarma.pklauncher

internal data class PublicReleaseApk(val url: String, val sha256: String)

private val assetRows = Regex("""<li\b[^>]*>(.*?)</li>""", RegexOption.DOT_MATCHES_ALL)
private val assetDigest = Regex("""\bvalue="sha256:([0-9a-f]{64})"""", RegexOption.IGNORE_CASE)

internal fun publicReleaseApk(html: String, repository: String, tag: String): PublicReleaseApk? {
    val prefix = Regex.escape("/$repository/releases/download/$tag/")
    val apkLink = Regex("""\bhref="($prefix[^"/?#&]+\.apk)"""", RegexOption.IGNORE_CASE)
    val (link, row) = assetRows.findAll(html).flatMap { row ->
        apkLink.findAll(row.value).map { it.groupValues[1] to row.value }
    }.singleOrNull() ?: return null
    val digest = assetDigest.findAll(row).singleOrNull()?.groupValues?.get(1) ?: return null
    return PublicReleaseApk("https://github.com$link", digest.lowercase())
}

internal fun githubRetryAt(now: Long, retryAfter: String?, reset: String?, remaining: String?): Long {
    val delay = retryAfter?.toLongOrNull()?.takeIf { it > 0 }?.coerceAtMost(86_400)
    val windowReset = reset?.toLongOrNull()?.takeIf { remaining == "0" && it > now }
    return maxOf(delay?.let { now + it } ?: now, windowReset ?: now)
        .takeIf { it > now } ?: (now + 60)
}
