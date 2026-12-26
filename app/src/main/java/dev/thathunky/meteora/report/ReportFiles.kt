package dev.thathunky.meteora.report

import java.io.File
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** What every report says about the app and the phone. */
data class ReportAbout(val app: String, val code: Int, val build: String, val android: Int, val model: String, val lang: String)

enum class CrashKind(val wire: String) { Crash("crash"), NotResponding("anr"), Native("native") }

/**
 * Today's counters and the reports waiting to be sent, as files in [dir]. No Android in here.
 * Safe to call from any thread, the crashing one included.
 */
class ReportFiles(private val dir: File, private val about: () -> ReportAbout) {
    private val today = File(dir, "today.json")
    private var day: String? = null
    private val counts = sortedMapOf<String, Int>()

    init {
        runCatching {
            val o = Json.parseToJsonElement(today.readText()).jsonObject
            o.getValue("counts").jsonObject.forEach { (k, n) -> counts[k] = n.jsonPrimitive.int }
            day = o.getValue("day").jsonPrimitive.content
        }.onFailure { counts.clear() }
    }

    /** True for the first count of a day. */
    @Synchronized fun count(key: String, on: String): Boolean {
        closeBefore(on)
        val first = day == null
        day = on
        counts[key] = ((counts[key] ?: 0) + 1).coerceAtMost(MOST)
        write(today, buildJsonObject { put("day", on); put("counts", numbers()) })
        return first
    }

    /** A day that is over becomes a report. */
    @Synchronized fun closeBefore(on: String) {
        val was = day ?: return
        if (was == on) return
        if (counts.isNotEmpty()) queue("day", was) { put("counts", numbers()) }
        dropToday()
    }

    @Synchronized fun crash(kind: CrashKind, on: String, trace: List<String>) =
        queue(kind.wire, on) { put("trace", JsonArray(trace.map(::JsonPrimitive))) }

    /** Oldest first. */
    fun waiting(): List<File> = dir.listFiles { f -> f.name.startsWith(OUT) && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }

    /** What a report sent now would hold, for the owner to read. */
    @Synchronized fun preview(on: String): JsonObject = body("day", on) { put("counts", numbers()) }

    @Synchronized fun clearCounts() {
        dropToday()
        waiting().filter { "-day-" in it.name }.forEach { it.delete() }
    }

    @Synchronized fun clearCrashes() = waiting().filterNot { "-day-" in it.name }.forEach { it.delete() }

    private fun dropToday() {
        counts.clear()
        day = null
        today.delete()
    }

    private fun numbers() = JsonObject(counts.mapValues { JsonPrimitive(it.value) })

    private fun body(kind: String, on: String, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject {
        val a = about()
        put("v", 1)
        // For this one report: sent again after a lost answer, it is not counted twice.
        put("id", UUID.randomUUID().toString())
        put("kind", kind)
        put("day", on)
        put("app", a.app.take(40))
        put("code", a.code)
        put("build", a.build)
        put("android", a.android)
        put("model", a.model.take(80))
        put("lang", a.lang.take(20))
        more()
    }

    private fun queue(kind: String, on: String, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        // A crash on every start must not fill the phone; the newest say as much.
        waiting().dropLast(MOST_WAITING - 1).forEach { it.delete() }
        write(File(dir, "$OUT${System.currentTimeMillis()}-$kind-${UUID.randomUUID()}.json"), body(kind, on, more))
    }

    /** Whole or not at all: the app may be dying. */
    private fun write(file: File, o: JsonObject) {
        dir.mkdirs()
        val part = File(dir, "${file.name}.part")
        part.writeText(o.toString())
        part.renameTo(file)
    }

    companion object {
        private const val OUT = "out-"
        private const val MOST = 999_999
        const val MOST_WAITING = 20
        private const val MOST_CAUSES = 5
        private const val MOST_FRAMES = 60

        /** The types and the code lines. Not the messages: they can hold video ids, titles and addresses. */
        fun traceOf(error: Throwable): List<String> = buildList {
            val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
            var e: Throwable? = error
            while (e != null && seen.size < MOST_CAUSES && seen.add(e)) {
                add(((if (seen.size > 1) "Caused by: " else "") + e.javaClass.name).take(400))
                e.stackTrace.take(MOST_FRAMES).forEach { add("at $it".take(400)) }
                e = e.cause
            }
        }

        /** The main thread's code lines out of Android's "not responding" trace. */
        fun mainThreadOf(lines: Sequence<String>): List<String> = lines
            .dropWhile { !it.startsWith("\"main\"") }.drop(1).takeWhile { it.isNotBlank() }
            .map { it.trim() }.filter { it.startsWith("at ") }.take(MOST_FRAMES).map { it.take(400) }.toList()
    }
}
