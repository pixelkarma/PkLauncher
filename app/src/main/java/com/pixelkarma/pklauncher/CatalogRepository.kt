package com.pixelkarma.pklauncher

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal data class CatalogApp(
    val name: String,
    val description: String,
    val icon: String,
    val releases: String,
    val packageId: String,
    val versionFormat: VersionFormat,
) {
    val repository: String get() = releases.removePrefix("https://github.com/").removeSuffix("/releases")
}

internal data class Release(
    val id: Long,
    val versionName: String,
    val versionCode: Long,
    val downloadUrl: String,
    val size: Long,
    val sha256: String?,
)

internal data class AppEntry(
    val app: CatalogApp,
    val installed: PackageInfo?,
    val release: Release?,
    val ready: Boolean,
    val issue: String? = null,
) {
    val canDownload: Boolean
        get() = release != null && release.versionCode > (installed?.longVersionCode ?: 0)
    val hasUpdate: Boolean get() = installed != null && canDownload
}

internal class CatalogRepository(private val context: Context) {
    private val bundledCatalog by lazy { context.assets.open("catalog.json").use { it.readBytes() } }
    private val bundledRevision by lazy { catalogRevision(bundledCatalog) }
    private val catalogFile by lazy { AtomicFile(File(context.filesDir, "catalog-$bundledRevision.json")) }
    private val downloads = File(context.filesDir, "downloads")
    private val cache = File(context.filesDir, "release-cache")
    private val packages = context.packageManager

    suspend fun localEntries() = withContext(Dispatchers.IO) { readCatalog().map(::entry) }

    suspend fun refresh(onCatalog: (List<AppEntry>, String?) -> Unit = { _, _ -> }): List<AppEntry> =
        withContext(Dispatchers.IO) {
            refreshLock.withLock {
                var catalogIssue: String? = null
                val apps = try {
                    val bytes = get("${catalogBase}catalog.json?bundled=$bundledRevision", MAX_JSON, revalidate = true)
                    parseCatalog(bytes).also { catalogFile.write(bytes) }
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    catalogIssue = "Catalog refresh unavailable. Using the saved list."
                    readCatalog()
                }
                onCatalog(apps.map(::entry), catalogIssue)
                apps.map { app ->
                    currentCoroutineContext().ensureActive()
                    try {
                        val release = fetchRelease(app)
                        val persisted = JSONObject()
                            .put("versionName", release.versionName)
                            .put("versionCode", release.versionCode)
                            .put("id", release.id)
                            .put("downloadUrl", release.downloadUrl)
                            .put("size", release.size)
                            .put("sha256", release.sha256 ?: JSONObject.NULL)
                        releaseFile(app).write(persisted.toString().encodeToByteArray())
                        entry(app, release)
                    } catch (e: Exception) {
                        currentCoroutineContext().ensureActive()
                        if (e is ReleaseUnavailable) synchronized(diskLock) { releaseFile(app).delete() }
                        entry(app).copy(issue = e.message ?: "Couldn't check for a release")
                    }
                }
            }
        }

    fun entry(app: CatalogApp, release: Release? = cachedRelease(app)): AppEntry {
        val installed = try {
            packages.getPackageInfo(app.packageId, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        val ready = release != null && release.versionCode > (installed?.longVersionCode ?: 0) &&
            fileFor(app, release).let { it.isFile && it.length() == release.size }
        return AppEntry(app, installed, release, ready)
    }

    suspend fun icon(app: CatalogApp): Bitmap? = withContext(Dispatchers.IO) {
        val cached = AtomicFile(File(context.cacheDir, "icons/${app.icon.substringAfterLast('/')}"))
        val bundled = runCatching {
            if (app.icon == "artwork/appicon.png") {
                decodeIcon { options ->
                    BitmapFactory.decodeResource(context.resources, R.mipmap.pklauncher_artwork, options)
                }
            } else {
                context.assets.open(app.icon).use { decodeIcon(it.readBytes()) }
            }
        }.getOrNull()
        if (bundled != null) return@withContext bundled
        runCatching { decodeIcon(cached.read()) }.getOrNull()?.let { return@withContext it }
        runCatching {
            val bytes = get(catalogBase + app.icon, MAX_ICON)
            decodeIcon(bytes)?.also { cached.write(bytes) }
        }.getOrNull()
    }

    suspend fun download(app: CatalogApp, release: Release, progress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val destination = fileFor(app, release)
            check(downloads.isDirectory || downloads.mkdirs()) { "Couldn't create the downloads folder" }
            val partial = File.createTempFile("download-", ".apk", downloads)
            try {
                val coroutine = currentCoroutineContext()
                open(release.downloadUrl) { stream ->
                    partial.outputStream().use { output ->
                        var total = 0L
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutine.ensureActive()
                            val count = stream.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= release.size) { "APK is larger than the release asset" }
                            output.write(buffer, 0, count)
                            progress(total.toFloat() / release.size)
                        }
                    }
                }
                validate(app, release, partial)
                coroutine.ensureActive()
                check(partial.renameTo(destination)) { "Couldn't save the downloaded APK" }
                downloads.listFiles()?.filter {
                    it.name.startsWith("${app.packageId}-") && it != destination
                }?.forEach { it.delete() }
            } finally {
                partial.delete()
            }
        }

    suspend fun apkForInstall(app: CatalogApp, release: Release): File = withContext(Dispatchers.IO) {
        fileFor(app, release).also { file ->
            try {
                validate(app, release, file)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }
    }

    private fun validate(app: CatalogApp, release: Release, file: File) {
        check(file.isFile && file.length() == release.size) { "The APK download is incomplete" }
        release.sha256?.let { expected ->
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == expected) {
                "The APK checksum doesn't match GitHub"
            }
        }
        val archive = packages.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
        check(archive?.packageName == app.packageId && archive.longVersionCode == release.versionCode) {
            "The APK package or version doesn't match the catalog and VERSION file"
        }
        check(archive.signingInfo?.apkContentsSigners?.isNotEmpty() == true) { "The APK must be signed" }
        check(release.versionCode > (entry(app, release).installed?.longVersionCode ?: 0)) {
            "This version is already installed or older than the installed version"
        }
    }

    private fun fetchRelease(app: CatalogApp): Release {
        val cached = cachedRelease(app)
        val release = if (System.currentTimeMillis() / 1000 < githubApiRetryAt) {
            fetchPublicRelease(app, cached)
        } else {
            try {
                fetchApiRelease(app)
            } catch (e: HttpFailure) {
                githubApiRetryAt = e.retryAt ?: throw e
                fetchPublicRelease(app, cached)
            }
        }
        // Preserve downloaded APKs when the same asset is discovered through a different endpoint.
        return if (cached != null && cached.downloadUrl == release.downloadUrl && cached.size == release.size &&
            (cached.sha256 == null || release.sha256 == null || cached.sha256 == release.sha256)
        ) release.copy(id = cached.id, sha256 = release.sha256 ?: cached.sha256) else release
    }

    private fun fetchApiRelease(app: CatalogApp): Release {
        val endpoint = "https://api.github.com/repos/${app.repository}/releases/latest"
        val json = try {
            JSONObject(get(endpoint, MAX_JSON).decodeToString())
        } catch (e: HttpFailure) {
            if (e.code == 404) throw ReleaseUnavailable("No accessible stable GitHub release")
            throw e
        }
        val assets = json.getJSONArray("assets")
        val apks = (0 until assets.length()).map(assets::getJSONObject).filter {
            it.getString("name").endsWith(".apk", ignoreCase = true) && it.optString("state") == "uploaded"
        }
        val asset = apks.singleOrNull() ?: throw ReleaseUnavailable("The release must contain one APK")
        val url = asset.getString("browser_download_url")
        val digest = asset.optString("digest").removePrefix("sha256:").lowercase().takeIf { SHA256.matches(it) }
        return release(app, Uri.encode(json.getString("tag_name")), asset.getLong("id"), url, asset.getLong("size"), digest)
    }

    private fun fetchPublicRelease(app: CatalogApp, cached: Release?): Release {
        val tag = request("${app.releases}/latest", method = "HEAD") { connection ->
            val page = connection.url
            val tagPrefix = "/${app.repository}/releases/tag/"
            check(page.host == "github.com" && page.path.startsWith(tagPrefix, ignoreCase = true)) {
                "GitHub's latest release page is unavailable"
            }
            page.path.substring(tagPrefix.length).also {
                check(RELEASE_TAG.matches(it) && it != "." && it != "..") { "Unexpected GitHub release tag" }
            }
        }
        val html = get("${app.releases}/expanded_assets/$tag", MAX_JSON).decodeToString()
        val apk = publicReleaseApk(html, app.repository, tag) ?: throw IOException("Couldn't read the release APK from GitHub")
        val size = cached?.takeIf { it.downloadUrl == apk.url && it.sha256 == apk.sha256 }?.size
            ?: request(apk.url, method = "HEAD") { it.contentLengthLong }
        return release(app, tag, apk.sha256.take(15).toLong(16), apk.url, size, apk.sha256)
    }

    private fun release(app: CatalogApp, tag: String, id: Long, url: String, size: Long, digest: String?): Release {
        val versionName = try {
            get("https://raw.githubusercontent.com/${app.repository}/refs/tags/$tag/VERSION", 1024)
                .decodeToString().trim()
        } catch (e: HttpFailure) {
            if (e.code == 404) throw ReleaseUnavailable("The release tag has no accessible VERSION file")
            throw e
        }
        val code = try {
            app.versionFormat.read(versionName)
        } catch (e: IllegalArgumentException) {
            throw ReleaseUnavailable(e.message ?: "Invalid VERSION file")
        } catch (e: IllegalStateException) {
            throw ReleaseUnavailable(e.message ?: "Invalid VERSION file")
        }
        val expectedPrefix = "https://github.com/${app.repository}/releases/download/"
        check(url.startsWith(expectedPrefix, ignoreCase = true)) { "Unexpected GitHub download URL" }
        check(size in 1..MAX_APK) { "Unsupported APK size" }
        return Release(id, versionName, code, url, size, digest)
    }

    private fun cachedRelease(app: CatalogApp): Release? = runCatching {
        val json = JSONObject(releaseFile(app).read().decodeToString())
        Release(
            json.getLong("id"), json.getString("versionName"), json.getLong("versionCode"),
            json.getString("downloadUrl"), json.getLong("size"),
            json.optString("sha256").takeUnless { json.isNull("sha256") },
        )
    }.getOrNull()

    private fun readCatalog(): List<CatalogApp> =
        runCatching { parseCatalog(catalogFile.read()) }.getOrElse {
            parseCatalog(bundledCatalog)
        }

    private fun parseCatalog(bytes: ByteArray): List<CatalogApp> {
        val json = JSONObject(bytes.decodeToString())
        require(json.getInt("schema") == 1)
        val apps = json.getJSONArray("apps")
        return (0 until apps.length()).map { index ->
            val app = apps.getJSONObject(index)
            CatalogApp(
                app.getString("name"), app.getString("description"), app.getString("icon"),
                app.getString("releases"), app.getString("packageId"),
                VersionFormat.entries.first { it.key == app.optString("versionFormat", "code") },
            ).also {
                require(it.name.isNotBlank() && it.description.isNotBlank())
                require(ICON.matches(it.icon) && RELEASES.matches(it.releases) && PACKAGE.matches(it.packageId))
            }
        }.also { entries -> require(entries.distinctBy { it.packageId }.size == entries.size) }
    }

    private fun releaseFile(app: CatalogApp): AtomicFile {
        val format = app.versionFormat.key
        val repository = app.repository.replace('/', ':')
        return AtomicFile(File(cache, "${app.packageId}-$repository-$format.json"))
    }

    private fun fileFor(app: CatalogApp, release: Release): File =
        File(downloads, "${app.packageId}-${release.id}-${release.versionCode}.apk")

    private fun decodeIcon(bytes: ByteArray): Bitmap? = decodeIcon { options ->
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun decodeIcon(decode: (BitmapFactory.Options) -> Bitmap?): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(bounds)
        if (bounds.outWidth !in 1..4096 || bounds.outHeight !in 1..4096) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 256) sample *= 2
        return decode(BitmapFactory.Options().apply {
            inSampleSize = sample
        })
    }

    private fun get(url: String, limit: Int, revalidate: Boolean = false): ByteArray = open(url, revalidate) { stream ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            check(output.size() + count <= limit) { "GitHub response is too large" }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }

    private fun <T> open(start: String, revalidate: Boolean = false, read: (InputStream) -> T): T =
        request(start, revalidate) { it.inputStream.use(read) }

    private fun <T> request(
        start: String, revalidate: Boolean = false, method: String = "GET", read: (HttpsURLConnection) -> T,
    ): T {
        var url = URL(start)
        repeat(5) {
            check(url.protocol == "https" && (
                url.host == "github.com" || url.host.endsWith(".github.com") ||
                    url.host.endsWith(".githubusercontent.com")
                )) { "Unexpected GitHub connection" }
            val connection = url.openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = method
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                if (revalidate) {
                    connection.useCaches = false
                    connection.setRequestProperty("Cache-Control", "no-cache")
                }
                if (url.host == "api.github.com") {
                    connection.setRequestProperty("Accept", "application/vnd.github+json")
                }
                when (val code = connection.responseCode) {
                    in 200..299 -> return read(connection)
                    in 300..399 -> url = URL(url, connection.getHeaderField("Location") ?: error("Invalid redirect"))
                    else -> {
                        val retryAt = if (url.host == "api.github.com" && (code == 403 || code == 429)) {
                            githubRetryAt(System.currentTimeMillis() / 1000,
                                connection.getHeaderField("Retry-After"), connection.getHeaderField("X-RateLimit-Reset"),
                                connection.getHeaderField("X-RateLimit-Remaining"))
                        } else null
                        throw HttpFailure(code, retryAt)
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many GitHub redirects")
    }

    private fun AtomicFile.read(): ByteArray = synchronized(diskLock) { readFully() }

    private fun AtomicFile.write(bytes: ByteArray) = synchronized(diskLock) {
        val output = startWrite()
        try {
            output.write(bytes)
            finishWrite(output)
        } catch (e: Exception) {
            failWrite(output)
            throw e
        }
    }

    private class HttpFailure(val code: Int, val retryAt: Long?) : IOException("GitHub returned HTTP $code")
    private class ReleaseUnavailable(message: String) : IOException(message)

    private companion object {
        const val catalogBase = "https://raw.githubusercontent.com/pixelkarma/PkLauncher/main/"
        const val MAX_JSON = 1024 * 1024
        const val MAX_ICON = 1024 * 1024
        const val MAX_APK = 2L * 1024 * 1024 * 1024
        val refreshLock = Mutex()
        var githubApiRetryAt = 0L // Protected by refreshLock.
        val diskLock = Any()
        val ICON = Regex("artwork/appicon[.]png|catalog-icons/[A-Za-z0-9_-]+[.](png|webp|jpg)")
        val SHA256 = Regex("[a-f0-9]{64}")
        val RELEASES = Regex("https://github[.]com/[A-Za-z0-9-]+/[A-Za-z0-9_.-]+/releases")
        val RELEASE_TAG = Regex("[A-Za-z0-9._%+\\-]+")
        val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*([.][A-Za-z][A-Za-z0-9_]*)+")
    }
}

internal fun catalogRevision(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
