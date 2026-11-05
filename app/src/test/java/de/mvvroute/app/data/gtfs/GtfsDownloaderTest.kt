package de.mvvroute.app.data.gtfs

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GtfsDownloaderTest {

    private lateinit var server: MockWebServer
    private lateinit var downloader: GtfsDownloader
    private lateinit var targetDir: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        downloader = GtfsDownloader(feedUrl = server.url("/gesamt_gtfs.zip").toString())
        targetDir = Files.createTempDirectory("gtfs-download-test").toFile()
    }

    @After
    fun tearDown() {
        server.shutdown()
        targetDir.deleteRecursively()
    }

    @Test
    fun `checkForUpdate reports changed when there is no previous value`() = runTest {
        val result = downloader.checkForUpdate(previousLastModified = null)
        assertTrue(result.changed)
    }

    @Test
    fun `checkForUpdate reports unchanged when Last-Modified matches`() = runTest {
        server.enqueue(MockResponse().setHeader("Last-Modified", "Wed, 04 Nov 2026 10:00:00 GMT"))

        val result = downloader.checkForUpdate(previousLastModified = "Wed, 04 Nov 2026 10:00:00 GMT")

        assertFalse(result.changed)
        val recordedRequest = server.takeRequest()
        assertEquals("HEAD", recordedRequest.method)
    }

    @Test
    fun `checkForUpdate reports changed when Last-Modified differs`() = runTest {
        server.enqueue(MockResponse().setHeader("Last-Modified", "Wed, 04 Nov 2026 10:00:00 GMT"))

        val result = downloader.checkForUpdate(previousLastModified = "Tue, 03 Nov 2026 10:00:00 GMT")

        assertTrue(result.changed)
        assertEquals("Wed, 04 Nov 2026 10:00:00 GMT", result.lastModified)
    }

    @Test
    fun `checkForUpdate fails open to changed on a server error`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))

        val result = downloader.checkForUpdate(previousLastModified = "anything")

        assertTrue(result.changed)
    }

    @Test(expected = GtfsDownloadException::class)
    fun `downloadAndExtract surfaces a non-2xx response as a typed exception`() = runTest {
        server.enqueue(MockResponse().setResponseCode(503))
        downloader.downloadAndExtract(targetDir)
    }

    @Test
    fun `downloadAndExtract unpacks the zip and returns Last-Modified`() = runTest {
        val zipBytes = zipOf("stops.txt" to "stop_id,stop_name\nA,Station A\n")
        val body = okio.Buffer().write(zipBytes)
        server.enqueue(
            MockResponse()
                .setBody(body)
                .setHeader("Last-Modified", "Wed, 04 Nov 2026 10:00:00 GMT"),
        )

        val result = downloader.downloadAndExtract(targetDir)

        assertEquals("Wed, 04 Nov 2026 10:00:00 GMT", result.lastModified)
        val extractedStops = File(result.extractDir, "stops.txt")
        assertTrue(extractedStops.exists())
        assertEquals("stop_id,stop_name\nA,Station A\n", extractedStops.readText())
    }

    private fun zipOf(vararg entries: Pair<String, String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
