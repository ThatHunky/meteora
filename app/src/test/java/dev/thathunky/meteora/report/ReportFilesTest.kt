package dev.thathunky.meteora.report

import java.io.File
import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReportFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val about = ReportAbout("0.1.0", 4, "release", 36, "Maker One", "uk")
    private fun files() = ReportFiles(File(tmp.root, "reports")) { about }
    private fun File.json(): JsonObject = Json.parseToJsonElement(readText()).jsonObject
    private fun JsonObject.count(key: String) = getValue("counts").jsonObject[key]?.jsonPrimitive?.int

    @Test fun `counts outlive the process and a finished day becomes one report`() {
        assertTrue(files().count("opened", "2026-12-26"))
        val f = files()
        assertFalse(f.count("opened", "2026-12-26"))
        assertTrue(f.waiting().isEmpty())
        assertTrue(f.count("next", "2026-12-27"))
        val report = f.waiting().single().json()
        assertEquals("2026-12-26", report.getValue("day").jsonPrimitive.content)
        assertEquals(2, report.count("opened"))
        assertEquals(null, report.count("next"))
        assertEquals(1, f.preview("2026-12-27").count("next"))
    }

    @Test fun `a report has only the known fields`() {
        val f = files()
        f.count("opened", "2026-12-26")
        f.closeBefore("2026-12-27")
        assertEquals(setOf("v", "id", "kind", "day", "app", "code", "build", "android", "model", "lang", "counts"), f.waiting().single().json().keys)
    }

    @Test fun `a crash says the types and lines, never the messages`() {
        val e = IllegalStateException("Key \"SECRET\" was already used", IOException("https://SECRET"))
        val trace = ReportFiles.traceOf(e)
        assertEquals("java.lang.IllegalStateException", trace.first())
        assertTrue(trace.any { it == "Caused by: java.io.IOException" })
        assertTrue(trace.any { "ReportFilesTest" in it })
        assertFalse(trace.any { "SECRET" in it })
    }

    @Test fun `causes in a circle end`() {
        val a = RuntimeException()
        a.initCause(RuntimeException(a))
        assertEquals(2, ReportFiles.traceOf(a).count { !it.startsWith("at ") })
    }

    @Test fun `only the main thread's code is taken from a not-responding trace`() {
        val trace = """
            "other" prio=5
              at a.Other.run(O.kt:1)

            "main" prio=5 tid=1 Blocked
              | group="main"
              at b.Main.wait(M.kt:2)
              - waiting to lock <0x01> (a java.lang.Object)
              at b.Main.go(M.kt:3)

            "third" prio=5
              at c.Third.run(T.kt:4)
        """.trimIndent().lineSequence()
        assertEquals(listOf("at b.Main.wait(M.kt:2)", "at b.Main.go(M.kt:3)"), ReportFiles.mainThreadOf(trace))
    }

    @Test fun `switching one kind off leaves the other`() {
        val f = files()
        f.count("opened", "2026-12-26")
        f.crash(CrashKind.Crash, "2026-12-26", listOf("a"))
        f.closeBefore("2026-12-27")
        f.count("opened", "2026-12-27")
        f.clearCounts()
        assertEquals("crash", f.waiting().single().json().getValue("kind").jsonPrimitive.content)
        assertEquals(null, files().preview("2026-12-27").count("opened"))
        f.clearCrashes()
        assertTrue(f.waiting().isEmpty())
    }

    @Test fun `a crash on every start does not pile up`() {
        val f = files()
        repeat(ReportFiles.MOST_WAITING + 5) { f.crash(CrashKind.Crash, "2026-12-26", listOf("a")) }
        assertEquals(ReportFiles.MOST_WAITING, f.waiting().size)
    }

    @Test fun `a damaged file is started over`() {
        File(tmp.root, "reports").mkdirs()
        File(tmp.root, "reports/today.json").writeText("{")
        assertTrue(files().count("opened", "2026-12-26"))
    }

    @Test fun `metric keys are what the server takes, each once`() {
        val keys = Metric.entries.map { it.key }
        assertTrue(keys.all { Regex("[a-z0-9_]{1,40}").matches(it) })
        assertEquals(keys.size, keys.toSet().size)
        assertEquals("start_under_half", Metric.startedAfter(499).key)
        assertEquals("start_over10", Metric.startedAfter(10_000).key)
    }

    @Test fun `only a report the server calls wrong is given up`() {
        assertEquals(listOf(Sent.Done, Sent.Never, Sent.Later, Sent.Later, Sent.Later, Sent.Later), listOf(204, 400, 403, 404, 429, 503).map(::sentFor))
    }
}
