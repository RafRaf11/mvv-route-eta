package de.mvvroute.app.data.gtfs

import java.io.Reader

private const val READ_BUFFER_SIZE = 65536

/**
 * A minimal streaming RFC4180-ish CSV reader for GTFS files: fields are comma-separated, may be
 * wrapped in double quotes (required when a field contains a comma), and a doubled quote ("")
 * inside a quoted field is a literal quote. Reads one row at a time without buffering the whole
 * file, which matters for MVV's ~260MB stop_times.txt.
 *
 * Characters are pulled from the underlying [Reader] in bulk into a [CharArray] and scanned by
 * array index, not one at a time: `Reader.read()` (the single-char overload) is a synchronized
 * call, so using it in a ~260-million-character loop costs that synchronization on every single
 * character - measured at over 10x slower than batch reads for this exact file.
 */
class GtfsCsvReader(private val input: Reader) : AutoCloseable {
    private val buffer = CharArray(READ_BUFFER_SIZE)
    private var bufferLen = 0
    private var bufferPos = 0
    private var eof = false

    /** Returns the next row's fields, or null at end of file. Blank trailing lines are skipped. */
    fun readRow(): List<String>? {
        val fields = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var sawAnyChar = false
        var rowDone = false

        while (!rowDone) {
            val c = nextChar()
            if (c == -1) {
                if (!sawAnyChar && fields.isEmpty() && field.isEmpty()) return null
                // Flush whatever was accumulated in the final field - there's no trailing
                // delimiter to trigger that at end of file.
                fields.add(field.toString())
                rowDone = true
                break
            }
            sawAnyChar = true
            when {
                inQuotes -> {
                    if (c == '"'.code) {
                        val next = peekChar()
                        if (next == '"'.code) {
                            field.append('"')
                            consumePeeked()
                        } else {
                            inQuotes = false
                        }
                    } else {
                        field.append(c.toChar())
                    }
                }
                c == '"'.code -> inQuotes = true
                c == ','.code -> {
                    fields.add(field.toString())
                    field.clear()
                }
                c == '\r'.code -> {
                    // Consume an optional following '\n' to treat CRLF as one line break.
                    if (peekChar() == '\n'.code) consumePeeked()
                    fields.add(field.toString())
                    field.clear()
                    rowDone = true
                }
                c == '\n'.code -> {
                    fields.add(field.toString())
                    field.clear()
                    rowDone = true
                }
                else -> field.append(c.toChar())
            }
        }

        // Skip fully blank lines (common trailing newline at EOF).
        if (fields.size == 1 && fields[0].isEmpty()) {
            return readRow()
        }
        return fields
    }

    private fun fillBufferIfNeeded(): Boolean {
        if (bufferPos < bufferLen) return true
        if (eof) return false
        val read = input.read(buffer)
        if (read <= 0) {
            eof = true
            return false
        }
        bufferLen = read
        bufferPos = 0
        return true
    }

    private fun nextChar(): Int {
        if (!fillBufferIfNeeded()) return -1
        return buffer[bufferPos++].code
    }

    private fun peekChar(): Int {
        if (!fillBufferIfNeeded()) return -1
        return buffer[bufferPos].code
    }

    private fun consumePeeked() {
        bufferPos++
    }

    override fun close() {
        input.close()
    }
}

/** Reads a GTFS table header-first, exposing each subsequent row as a name -> value map. */
class GtfsTableReader(reader: Reader) : AutoCloseable {
    private val csv = GtfsCsvReader(reader)
    private val header: List<String>

    init {
        val headerRow = csv.readRow() ?: emptyList()
        // MVV's files are UTF-8 with a BOM; strip it from the first header cell if present.
        header = headerRow.mapIndexed { i, h -> if (i == 0) h.removePrefix("\uFEFF") else h }
    }

    /**
     * Invokes [action] once per data row with a name -> value map. The same mutable map instance
     * is reused across calls (cleared and refilled) rather than allocated fresh each time - across
     * ~2.3 million rows, that's 2.3 million fewer HashMap allocations. [action] must not retain
     * the map past its own invocation.
     */
    fun forEachRow(action: (Map<String, String>) -> Unit) {
        val reusableRow = HashMap<String, String>(header.size * 2)
        while (true) {
            val row = csv.readRow() ?: break
            if (row.size == 1 && row[0].isEmpty()) continue
            reusableRow.clear()
            for (i in header.indices) {
                reusableRow[header[i]] = row.getOrElse(i) { "" }
            }
            action(reusableRow)
        }
    }

    override fun close() = csv.close()
}
