package de.mvvroute.app.data.gtfs

import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Downloads and unpacks MVV's official, CC-BY-licensed "Gesamt" GTFS feed (the whole MVV network:
 * S-Bahn, U-Bahn, Tram, Stadt- and Regionalbus). See
 * https://www.mvv-muenchen.de/en/service-support/mvv-content-for-developers/
 */
class GtfsDownloader(private val client: OkHttpClient = OkHttpClient()) {

    suspend fun downloadAndExtract(targetDir: File): File = withContext(Dispatchers.IO) {
        targetDir.mkdirs()
        val zipFile = File(targetDir, "gesamt_gtfs.zip")

        val request = Request.Builder()
            .url(FEED_URL)
            .header("User-Agent", "MvvRouteEta/1.0 (personal use; +https://www.mvv-muenchen.de)")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                error("GTFS download failed: HTTP ${response.code}")
            }
            val body = response.body ?: error("GTFS download failed: empty response body")
            zipFile.outputStream().use { out -> body.byteStream().copyTo(out) }
        }

        val extractDir = File(targetDir, "extracted")
        extractDir.deleteRecursively()
        extractDir.mkdirs()
        ZipInputStream(zipFile.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                // GTFS zips are flat; guard against path traversal from a malformed/malicious entry.
                val name = File(entry.name).name
                File(extractDir, name).outputStream().use { out -> zip.copyTo(out) }
            }
        }
        zipFile.delete()

        extractDir
    }

    companion object {
        const val FEED_URL = "https://www.mvv-muenchen.de/fileadmin/mediapool/developer/opendata/gesamt_gtfs.zip"
    }
}
