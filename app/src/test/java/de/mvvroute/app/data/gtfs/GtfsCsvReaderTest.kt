package de.mvvroute.app.data.gtfs

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GtfsCsvReaderTest {

    @Test
    fun `splits simple comma separated fields`() {
        val reader = GtfsCsvReader(StringReader("a,b,c\n1,2,3\n"))
        assertEquals(listOf("a", "b", "c"), reader.readRow())
        assertEquals(listOf("1", "2", "3"), reader.readRow())
        assertNull(reader.readRow())
    }

    @Test
    fun `keeps a comma that is inside quotes as part of one field`() {
        val reader = GtfsCsvReader(StringReader("\"route_id\",\"route_long_name\"\n\"r1\",\"Hauptbahnhof - Ostbahnhof, via Marienplatz\"\n"))
        assertEquals(listOf("route_id", "route_long_name"), reader.readRow())
        assertEquals(listOf("r1", "Hauptbahnhof - Ostbahnhof, via Marienplatz"), reader.readRow())
    }

    @Test
    fun `unescapes a doubled quote inside a quoted field`() {
        val reader = GtfsCsvReader(StringReader("\"a\"\"b\",c\n"))
        assertEquals(listOf("a\"b", "c"), reader.readRow())
    }

    @Test
    fun `handles both CRLF and LF line endings`() {
        val reader = GtfsCsvReader(StringReader("a,b\r\nc,d\ne,f"))
        assertEquals(listOf("a", "b"), reader.readRow())
        assertEquals(listOf("c", "d"), reader.readRow())
        assertEquals(listOf("e", "f"), reader.readRow())
        assertNull(reader.readRow())
    }

    @Test
    fun `table reader strips a BOM from the first header cell and maps rows by name`() {
        val content = "﻿\"stop_id\",\"stop_name\"\n\"de:09162:6\",\"Hauptbahnhof\"\n"
        // forEachRow reuses one mutable map across rows (see its kdoc), so callers that need to
        // keep data past the callback must copy it - exactly as any real caller does today.
        val rows = mutableListOf<Map<String, String>>()
        GtfsTableReader(StringReader(content)).forEachRow { rows.add(it.toMap()) }

        assertEquals(1, rows.size)
        assertEquals("de:09162:6", rows[0]["stop_id"])
        assertEquals("Hauptbahnhof", rows[0]["stop_name"])
    }

    @Test
    fun `table reader's reused row map reflects only the current row at any time`() {
        val content = "a,b\n1,2\n3,4\n5,6\n"
        val seen = mutableListOf<Pair<String?, String?>>()
        GtfsTableReader(StringReader(content)).forEachRow { seen.add(it["a"] to it["b"]) }

        assertEquals(listOf("1" to "2", "3" to "4", "5" to "6"), seen)
    }
}
