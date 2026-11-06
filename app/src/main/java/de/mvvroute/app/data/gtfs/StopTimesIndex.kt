package de.mvvroute.app.data.gtfs

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.io.StringReader
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Byte ranges of each trip's rows in `stop_times.txt`, so a lookup for a handful of trips reads a
 * few kilobytes instead of streaming all ~260MB of the file.
 *
 * The MVV feed keeps each trip's rows together, but nothing here relies on that: a trip whose rows
 * are split across the file just gets several ranges. The index is built with one pass over the
 * raw bytes and saved next to the file, keyed on its size and modification time, so a new
 * timetable download rebuilds it and every other app start just loads it.
 */
class StopTimesIndex private constructor(
    private val stopTimesFile: File,
    private val headerLine: String,
    /** Per trip: alternating (offset, length) pairs, in file order. */
    private val rangesByTrip: Map<String, LongArray>,
) {
    /**
     * Calls [action] for every row belonging to one of [tripIds], as a column-name to value map.
     * Rows of one trip arrive in file order. The map is reused between calls.
     */
    fun forEachRowOfTrips(tripIds: Collection<String>, action: (Map<String, String>) -> Unit) {
        val ranges = tripIds.asSequence()
            .mapNotNull { rangesByTrip[it] }
            .flatMap { pairs -> (pairs.indices step 2).asSequence().map { pairs[it] to pairs[it + 1] } }
            .sortedBy { it.first }
            .toList()
        if (ranges.isEmpty()) return

        val header = GtfsCsvReader(StringReader(headerLine)).readRow().orEmpty()
            .mapIndexed { i, h -> if (i == 0) h.removePrefix("\uFEFF") else h }
        val row = HashMap<String, String>(header.size * 2)

        RandomAccessFile(stopTimesFile, "r").use { file ->
            var buffer = ByteArray(8192)
            for ((offset, length) in ranges) {
                if (length > buffer.size) buffer = ByteArray(length.toInt())
                file.seek(offset)
                file.readFully(buffer, 0, length.toInt())
                val csv = GtfsCsvReader(InputStreamReader(ByteArrayInputStream(buffer, 0, length.toInt()), Charsets.UTF_8))
                while (true) {
                    val fields = csv.readRow() ?: break
                    if (fields.size == 1 && fields[0].isEmpty()) continue
                    row.clear()
                    for (i in header.indices) row[header[i]] = fields.getOrElse(i) { "" }
                    action(row)
                }
            }
        }
    }

    companion object {
        private const val INDEX_FILE_NAME = "stop_times.idx"
        private const val FORMAT_VERSION = 1

        private val lock = Mutex()
        private var cached: StopTimesIndex? = null
        private var cachedStamp: Pair<Long, Long>? = null

        /** The index for [gtfsDir]'s stop_times.txt - from memory, from disk, or built now. Null if there's no file. */
        suspend fun forDirectory(gtfsDir: File): StopTimesIndex? = lock.withLock {
            val stopTimes = File(gtfsDir, "stop_times.txt")
            if (!stopTimes.isFile) return null
            val stamp = stopTimes.length() to stopTimes.lastModified()
            cached?.takeIf { cachedStamp == stamp && it.stopTimesFile == stopTimes }?.let { return it }

            val indexFile = File(gtfsDir, INDEX_FILE_NAME)
            val index = runCatching { readIndex(indexFile, stopTimes, stamp) }.getOrNull()
                ?: build(stopTimes).also { built -> runCatching { writeIndex(indexFile, built, stamp) } }
            cached = index
            cachedStamp = stamp
            index
        }

        /** One raw-byte pass: no CSV decoding beyond finding the trip_id column on each line. */
        internal fun build(stopTimes: File): StopTimesIndex {
            BufferedInputStream(FileInputStream(stopTimes), 1 shl 16).use { input ->
                val headerBytes = java.io.ByteArrayOutputStream()
                var position = 0L
                while (true) {
                    val b = input.read()
                    if (b == -1) break
                    position++
                    if (b == '\n'.code) break
                    headerBytes.write(b)
                }
                val headerLine = headerBytes.toString(Charsets.UTF_8.name()).trimEnd('\r')
                val header = GtfsCsvReader(StringReader(headerLine)).readRow().orEmpty()
                    .mapIndexed { i, h -> if (i == 0) h.removePrefix("\uFEFF") else h }
                val tripColumn = header.indexOf("trip_id").takeIf { it >= 0 } ?: 0

                val ranges = HashMap<String, MutableList<Long>>()
                val field = java.io.ByteArrayOutputStream(96)
                var currentTrip: String? = null
                var runStart = position
                var lineStart = position
                var column = 0
                var inQuotes = false
                var lineTrip: String? = null
                var lineHasContent = false

                fun closeRun(end: Long) {
                    val trip = currentTrip ?: return
                    val list = ranges.getOrPut(trip) { mutableListOf() }
                    // Merge with the previous range when it ends exactly here.
                    if (list.size >= 2 && list[list.size - 2] + list[list.size - 1] == runStart) {
                        list[list.size - 1] = list[list.size - 1] + (end - runStart)
                    } else {
                        list += runStart
                        list += end - runStart
                    }
                }

                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    for (i in 0 until read) {
                        val b = buffer[i].toInt()
                        position++
                        if (b == '\n'.code) {
                            if (column == tripColumn && lineTrip == null) lineTrip = field.toString(Charsets.UTF_8.name())
                            if (lineHasContent && lineTrip != null && lineTrip != currentTrip) {
                                closeRun(lineStart)
                                currentTrip = lineTrip
                                runStart = lineStart
                            }
                            lineStart = position
                            column = 0
                            inQuotes = false
                            lineTrip = null
                            lineHasContent = false
                            field.reset()
                            continue
                        }
                        if (b != '\r'.code) lineHasContent = true
                        when {
                            b == '"'.code -> inQuotes = !inQuotes
                            b == ','.code && !inQuotes -> {
                                if (column == tripColumn) lineTrip = field.toString(Charsets.UTF_8.name())
                                column++
                            }
                            column == tripColumn && b != '\r'.code -> field.write(b)
                        }
                    }
                }
                // A last line without a trailing newline.
                if (lineHasContent) {
                    if (column == tripColumn && lineTrip == null) lineTrip = field.toString(Charsets.UTF_8.name())
                    if (lineTrip != null && lineTrip != currentTrip) {
                        closeRun(lineStart)
                        currentTrip = lineTrip
                        runStart = lineStart
                    }
                }
                closeRun(position)

                return StopTimesIndex(stopTimes, headerLine, ranges.mapValues { it.value.toLongArray() })
            }
        }

        private fun writeIndex(indexFile: File, index: StopTimesIndex, stamp: Pair<Long, Long>) {
            val temp = File(indexFile.parentFile, indexFile.name + ".tmp")
            DataOutputStream(java.io.BufferedOutputStream(FileOutputStream(temp), 1 shl 16)).use { out ->
                out.writeInt(FORMAT_VERSION)
                out.writeLong(stamp.first)
                out.writeLong(stamp.second)
                out.writeUTF(index.headerLine)
                out.writeInt(index.rangesByTrip.size)
                for ((trip, pairs) in index.rangesByTrip) {
                    out.writeUTF(trip)
                    out.writeInt(pairs.size)
                    for (value in pairs) out.writeLong(value)
                }
            }
            temp.renameTo(indexFile)
        }

        private fun readIndex(indexFile: File, stopTimes: File, stamp: Pair<Long, Long>): StopTimesIndex? {
            if (!indexFile.isFile) return null
            DataInputStream(BufferedInputStream(FileInputStream(indexFile), 1 shl 16)).use { input ->
                if (input.readInt() != FORMAT_VERSION) return null
                if (input.readLong() != stamp.first || input.readLong() != stamp.second) return null
                val headerLine = input.readUTF()
                val count = input.readInt()
                val ranges = HashMap<String, LongArray>(count * 2)
                repeat(count) {
                    val trip = input.readUTF()
                    val size = input.readInt()
                    ranges[trip] = LongArray(size) { input.readLong() }
                }
                return StopTimesIndex(stopTimes, headerLine, ranges)
            }
        }
    }
}
