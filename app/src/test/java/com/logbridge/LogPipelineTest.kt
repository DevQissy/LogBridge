package com.logbridge

import com.logbridge.log.LogEntry
import com.logbridge.log.LogFilter
import com.logbridge.log.LogLevel
import com.logbridge.log.LogcatParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The terminal is only as good as the pipeline behind it: bytes arrive in arbitrary chunks, the
 * device interleaves every process and buffer, and the user filters that stream live.
 */
class LogPipelineTest {

    private fun parse(vararg lines: String): List<LogEntry> {
        val parser = LogcatParser()
        val entries = ArrayList<LogEntry>()
        val bytes = (lines.joinToString("\n") + "\n").toByteArray(Charsets.UTF_8)
        parser.feed(bytes, 0, bytes.size) { entries.add(it) }
        return entries
    }

    @Test
    fun `threadtime line is split into its fields`() {
        val line = "12-07 23:10:04.123  1234  1250 I ActivityManager: Start proc 5678:com.example.app"
        val entry = parse(line).single()

        assertEquals("12-07 23:10:04.123", entry.time)
        assertEquals(1234, entry.pid)
        assertEquals(1250, entry.tid)
        assertEquals(LogLevel.INFO, entry.level)
        assertEquals("ActivityManager", entry.tag)
        assertEquals("Start proc 5678:com.example.app", entry.message)
        assertEquals(line, entry.raw)
        assertFalse(entry.isCrash)
    }

    @Test
    fun `every level letter is recognised`() {
        val letters = listOf('V', 'D', 'I', 'W', 'E', 'F', 'A')
        val lines = letters.map { "12-07 23:10:04.123  1  2 $it Tag: msg" }.toTypedArray()

        val levels = parse(*lines).map { it.level }

        assertEquals(
            listOf(
                LogLevel.VERBOSE,
                LogLevel.DEBUG,
                LogLevel.INFO,
                LogLevel.WARN,
                LogLevel.ERROR,
                LogLevel.FATAL,
                LogLevel.ASSERT,
            ),
            levels,
        )
    }

    @Test
    fun `a line with an empty message keeps the empty message`() {
        val entry = parse("12-07 23:10:04.123  1  2 I Tag: ").single()

        assertEquals("", entry.message)
        assertEquals("Tag", entry.tag)
    }

    @Test
    fun `lines without a threadtime prefix inherit the last entry`() {
        val entries = parse(
            "12-07 23:10:04.123  1234  1250 E AndroidRuntime: FATAL EXCEPTION: main",
            "java.lang.IllegalStateException: boom",
            "\tat com.example.Main.onCreate(Main.kt:10)",
        )

        assertEquals(3, entries.size)
        assertEquals(1234, entries[1].pid)
        assertEquals(LogLevel.ERROR, entries[1].level)
        assertEquals("AndroidRuntime", entries[1].tag)
        assertEquals("java.lang.IllegalStateException: boom", entries[1].message)
        assertTrue(entries[2].isCrash)
    }

    @Test
    fun `a crash block does not leak into other processes`() {
        val entries = parse(
            "12-07 23:10:04.123  1234  1250 E AndroidRuntime: FATAL EXCEPTION: main",
            "12-07 23:10:04.130  1234  1250 E AndroidRuntime: \tat com.example.Main.onCreate(Main.kt:10)",
            "12-07 23:10:04.140  2000  2010 I ActivityManager: unrelated",
        )

        assertTrue(entries[0].isCrash)
        assertTrue(entries[1].isCrash)
        assertFalse(entries[2].isCrash)
    }

    @Test
    fun `an anr is treated as a crash`() {
        val entries = parse(
            "12-07 23:10:04.123  2000  2010 E ActivityManager: ANR in com.example.app",
        )

        assertTrue(entries.single().isCrash)
    }

    @Test
    fun `a multi byte character split across two chunks survives`() {
        val parser = LogcatParser()
        val entries = ArrayList<LogEntry>()
        val bytes = "12-07 23:10:04.123  1  2 I Tag: سلام دنیا\n".toByteArray(Charsets.UTF_8)

        // 33 bytes in: the first byte of "س", so the two halves of the character arrive apart.
        parser.feed(bytes, 0, 33) { entries.add(it) }
        parser.feed(bytes, 33, bytes.size - 33) { entries.add(it) }

        assertEquals(1, entries.size)
        assertEquals("سلام دنیا", entries.single().message)
    }

    @Test
    fun `an empty filter matches everything`() {
        val entries = parse(
            "12-07 23:10:04.123  1  2 V Verbose: a",
            "12-07 23:10:04.124  1  2 E Error: b",
        )
        val filter = LogFilter()

        assertTrue(filter.isIdentity)
        assertEquals(2, entries.count { filter.matches(it) })
    }

    @Test
    fun `level filter drops quieter lines`() {
        val entries = parse(
            "12-07 23:10:04.123  1  2 V Verbose: a",
            "12-07 23:10:04.124  1  2 W Warn: b",
            "12-07 23:10:04.125  1  2 E Error: c",
        )
        val filter = LogFilter(minLevel = LogLevel.WARN)

        val kept = entries.filter { filter.matches(it) }.map { it.level }

        assertEquals(listOf(LogLevel.WARN, LogLevel.ERROR), kept)
    }

    @Test
    fun `package filter keeps only the resolved pids`() {
        val entries = parse(
            "12-07 23:10:04.123  1234  1250 I App: mine",
            "12-07 23:10:04.124  2000  2010 I Other: not mine",
        )
        val filter = LogFilter(packageName = "com.example.app", pids = setOf(1234))

        assertEquals(listOf("mine"), entries.filter { filter.matches(it) }.map { it.message })
    }

    @Test
    fun `a package filter with no resolved pid matches nothing`() {
        // The app is not running (or `pidof` has not answered yet). Showing every process would
        // contradict "only this app", so nothing is shown and the panel explains why.
        val entries = parse("12-07 23:10:04.123  1234  1250 I App: mine")
        val filter = LogFilter(packageName = "com.example.app")

        assertEquals(0, entries.count { filter.matches(it) })
    }

    @Test
    fun `a package filter alone is not an identity filter`() {
        assertFalse(LogFilter(packageName = "com.example.app").isIdentity)
        assertTrue(LogFilter().isIdentity)
    }

    @Test
    fun `tag and text filters are case insensitive`() {
        val entries = parse("12-07 23:10:04.123  1  2 I MyTag: Hello World")

        assertTrue(LogFilter(tag = "mytag").matches(entries.single()))
        assertTrue(LogFilter(query = "hello").matches(entries.single()))
        assertFalse(LogFilter(query = "goodbye").matches(entries.single()))
    }

    @Test
    fun `crashes only keeps the crash block`() {
        val entries = parse(
            "12-07 23:10:04.123  1234  1250 I ActivityManager: normal",
            "12-07 23:10:04.130  1234  1250 E AndroidRuntime: FATAL EXCEPTION: main",
        )
        val filter = LogFilter(crashesOnly = true)

        assertEquals(1, entries.count { filter.matches(it) })
    }
}
