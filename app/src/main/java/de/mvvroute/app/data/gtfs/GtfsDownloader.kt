package de.mvvroute.app.data.gtfs

import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Thrown for any failure downloading or unpacking the GTFS feed; always safe to fall back to the last-imported data. */
class GtfsDownloadException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Result of a cheap pre-check against the feed's `Last-Modified` header, to decide whether the
 * full ~260MB download is actually worth doing.
 * @param changed false only when the server confirmed the same `Last-Modified` value as last time;
 *   true whenever the feed looks different *or* the check itself was inconclusive (no header, no
 *   previous value, or the request failed) - callers should always fall back to a full download
 *   in that case, never skip one on uncertain grounds.
 */
data class GtfsFeedCheckResult(val changed: Boolean, val lastModified: String?)

data class GtfsDownloadResult(val extractDir: File, val lastModified: String?)

/**
 * Downloads and unpacks MVV's official, CC-BY-licensed "Gesamt" GTFS feed (the whole MVV network:
 * S-Bahn, U-Bahn, Tram, Stadt- and Regionalbus). See
 * https://www.mvv-muenchen.de/en/service-support/mvv-content-for-developers/
 */
class GtfsDownloader(
    private val client: OkHttpClient = OkHttpClient(),
    private val feedUrl: String = FEED_URL,
) {

    /**
     * A single HEAD request to see if the feed has changed since [previousLastModified], without
     * downloading the (large) body. Safe to call before every "Update timetable" - on any doubt
     * (missing header, no previous value, network failure) it reports `changed = true` so the
     * caller does a full download rather than silently serving stale data.
     */
    suspend fun checkForUpdate(previousLastModified: String?): GtfsFeedCheckResult = withContext(Dispatchers.IO) {
        if (previousLastModified == null) return@withContext GtfsFeedCheckResult(changed = true, lastModified = null)

        val request = Request.Builder()
            .url(feedUrl)
            .head()
            .header("User-Agent", "MvvRouteEta/1.0 (personal use; +https://www.mvv-muenchen.de)")
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext GtfsFeedCheckResult(changed = true, lastModified = null)
                val lastModified = response.header("Last-Modified")
                GtfsFeedCheckResult(changed = lastModified == null || lastModified != previousLastModified, lastModified = lastModified)
            }
        } catch (e: IOException) {
            GtfsFeedCheckResult(changed = true, lastModified = null)
        }
    }

    /** @return the directory the feed was extracted into, plus the response's `Last-Modified` header (if any), for [checkForUpdate] next time. */
    suspend fun downloadAndExtract(targetDir: File): GtfsDownloadResult = withContext(Dispatchers.IO) {
        targetDir.mkdirs()
        val zipFile = File(targetDir, "gesamt_gtfs.zip")

        val request = Request.Builder()
            .url(feedUrl)
            .header("User-Agent", "MvvRouteEta/1.0 (personal use; +https://www.mvv-muenchen.de)")
            .build()

        val lastModified = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw GtfsDownloadException("GTFS download failed: HTTP ${response.code}")
                }
                val body = response.body ?: throw GtfsDownloadException("GTFS download failed: empty response body")
                zipFile.outputStream().use { out -> body.byteStream().copyTo(out) }
                response.header("Last-Modified")
            }
        } catch (e: GtfsDownloadException) {
            throw e
        } catch (e: IOException) {
            throw GtfsDownloadException("GTFS download failed: ${e.message}", e)
        }

        val extractDir = File(targetDir, "extracted")
        extractDir.deleteRecursively()
        extractDir.mkdirs()
        try {
            ZipInputStream(zipFile.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    // GTFS zips are flat; guard against path traversal from a malformed/malicious entry.
                    val name = File(entry.name).name
                    File(extractDir, name).outputStream().use { out -> zip.copyTo(out) }
                }
            }
        } catch (e: IOException) {
            throw GtfsDownloadException("GTFS feed extraction failed: ${e.message}", e)
        }
        zipFile.delete()

        GtfsDownloadResult(extractDir, lastModified)
    }

    companion object {
        const val FEED_URL = "https://www.mvv-muenchen.de/fileadmin/mediapool/developer/opendata/gesamt_gtfs.zip"
    }
}
