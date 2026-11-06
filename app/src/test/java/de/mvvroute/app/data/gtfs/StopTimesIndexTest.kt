package de.mvvroute.app.data.gtfs

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StopTimesIndexTest {
    @get:Rule val folder = TemporaryFolder()

    private val content = "﻿\"trip_id\",\"arrival_time\",\"departure_time\",\"stop_id\",\"stop_sequence\"\n" +
        "\"t1\",\"08:00:00\",\"08:00:00\",\"a\",\"1\"\n" +
        "\"t1\",\"08:05:00\",\"08:05:00\",\"b\",\"2\"\n" +
        "\"t2\",\"09:00:00\",\"09:00:00\",\"a\",\"1\"\n" +
        "\"t2\",\"09:07:00\",\"09:07:00\",\"Straße, Süd\",\"2\"\n" +
        "\"t1\",\"08:10:00\",\"08:10:00\",\"c\",\"3\"\r\n" +
        "\"t3\",\"10:00:00\",\"10:00:00\",\"a\",\"1\""

    private fun rowsFor(index: StopTimesIndex, vararg trips: String): List<String> {
        val rows = mutableListOf<String>()
        index.forEachRowOfTrips(trips.toList()) { row -> rows += "${row["trip_id"]}@${row["stop_id"]}#${row["stop_sequence"]}" }
        return rows
    }

    @Test
    fun `reads only the requested trips, including split and unterminated runs`() = runBlocking {
        val dir = folder.newFolder("gtfs")
        dir.resolve("stop_times.txt").writeText(content)

        val index = StopTimesIndex.forDirectory(dir)!!
        assertEquals(listOf("t1@a#1", "t1@b#2", "t1@c#3"), rowsFor(index, "t1"))
        assertEquals(listOf("t2@a#1", "t2@Straße, Süd#2"), rowsFor(index, "t2"))
        assertEquals(listOf("t3@a#1"), rowsFor(index, "t3"))
        assertEquals(emptyList<String>(), rowsFor(index, "missing"))
    }

    @Test
    fun `index saved to disk gives the same answers after a reload`() = runBlocking {
        val dir = folder.newFolder("gtfs2")
        dir.resolve("stop_times.txt").writeText(content)
        StopTimesIndex.forDirectory(dir)
        assertEquals(true, dir.resolve("stop_times.idx").isFile)

        val reloaded = StopTimesIndex.forDirectory(dir)!!
        assertEquals(listOf("t2@a#1", "t2@Straße, Süd#2", "t3@a#1"), rowsFor(reloaded, "t3", "t2"))
    }
}
