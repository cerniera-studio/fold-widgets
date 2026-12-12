package com.fergusonconsultancy.foldwidgets

import android.content.Context
import com.google.mlkit.genai.common.*
import com.google.mlkit.genai.prompt.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Riga (12 Dec 2026): a test, in Settings › Momento, of one line written for the moment by Gemini
 * Nano on the phone (ML Kit's Prompt API, through AICore). Nothing leaves the phone. The widget
 * doesn't use it yet: this answers first whether Nano runs on this Fold, how fast, and whether the
 * line is worth having over the notes.
 *
 * The rules still decide what is true. Nano is given Momento's facts as they stand and asked only to
 * choose and word; then [check] makes sure every time, number and name in its line appears in those
 * facts. A line that fails is not shown as an answer, and the notes would stand instead.
 */
object Riga {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val model by lazy { Generation.getClient() }

    /** Where Nano stands on this phone, in plain words, and whether it can be used now. */
    class State(val words: String, val ready: Boolean, val downloadable: Boolean)

    fun state(done: (State) -> Unit) = scope.launch {
        val s = runCatching {
            when (withContext(Dispatchers.IO) { model.checkStatus() }) {
                FeatureStatus.AVAILABLE -> State("Gemini Nano is on this phone and ready.", true, false)
                FeatureStatus.DOWNLOADABLE -> State("This phone can run Gemini Nano. Its model needs downloading first (Wi-Fi recommended).", false, true)
                FeatureStatus.DOWNLOADING -> State("Gemini Nano is downloading. Look again in a few minutes.", false, false)
                else -> State("Gemini Nano isn't available on this phone, so the notes stay as they are.", false, false)
            }
        }.getOrElse { State("AICore couldn't be reached (${it.javaClass.simpleName}: ${it.message ?: "no detail"}). Updating Android AICore from the Play Store may help.", false, false) }
        done(s)
    }

    fun download(progress: (String) -> Unit, done: () -> Unit) = scope.launch {
        runCatching {
            model.download().collect { st ->
                when (st) {
                    is DownloadStatus.DownloadStarted -> progress("Downloading…")
                    is DownloadStatus.DownloadProgress -> progress("Downloading · ${st.totalBytesDownloaded / 1_000_000} MB so far")
                    is DownloadStatus.DownloadFailed -> progress("The download failed: ${st.e.message ?: "no detail"}. Try again on Wi-Fi in a few minutes.")
                    else -> progress("Downloaded.")
                }
            }
        }.onFailure { progress("The download failed: ${it.message ?: "no detail"}.") }
        done()
    }

    /** Momento's facts for widget [id] as they stand: the face, then each note it could show. */
    fun facts(c: Context, id: Int): List<String> {
        val r = Momento.read(c, id)
        val zone = java.time.ZoneId.systemDefault()
        val now = java.time.ZonedDateTime.now(zone)
        val out = mutableListOf("Now: ${now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK)} " +
            java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(now))
        val face = when (r.face) {
            Kind.MUSIC -> runCatching { Media.now(c) }.getOrNull()?.let { "${if (it.playing) "Playing" else "Paused"} in ${it.app}: ${it.title}" + if (it.artist.isNotBlank()) " by ${it.artist}" else "" }
            else -> null
        }
        out += "The widget shows: ${r.face.name.lowercase()}" + (face?.let { " ($it)" } ?: "")
        r.offered?.let { out += "Why: ${it.why}" }
        Momento.candidates(c, id, r).forEach { out += it.second }
        return out
    }

    private fun prompt(facts: List<String>) = """
        You write the one line shown under a phone home-screen widget. British English, plain and calm, at most 70 characters, no emoji, no quotation marks.
        Use only the facts below. Add nothing that is not in them: no new times, numbers, names or advice beyond what follows directly from them.
        Choose what matters most now. Join two facts only when one bears on the other (rain and somewhere to go; a pod ending near leave time).
        Do not repeat what the widget itself shows. Reply with the line only.

        Facts:
        ${facts.joinToString("\n") { "- $it" }}
    """.trimIndent()

    /** A line, its time taken in ms, and what failed the check (empty: passed). */
    class Result(val line: String, val ms: Long, val failed: List<String>, val error: String? = null)

    fun write(facts: List<String>, done: (Result) -> Unit) = scope.launch {
        val t0 = System.nanoTime()
        val res = runCatching {
            val resp = withContext(Dispatchers.IO) {
                model.generateContent(generateContentRequest(TextPart(prompt(facts))) {
                    temperature = 0.2f; topK = 10; candidateCount = 1; maxOutputTokens = 48
                })
            }
            val line = resp.candidates.firstOrNull()?.text?.trim()?.lines()?.firstOrNull()?.trim('"', ' ').orEmpty()
            Result(line, (System.nanoTime() - t0) / 1_000_000, check(line, facts))
        }.getOrElse { Result("", (System.nanoTime() - t0) / 1_000_000, emptyList(), "${it.javaClass.simpleName}: ${it.message ?: "no detail"}") }
        done(res)
    }

    /**
     * Everything in [line] that the facts don't hold: times (17:30), numbers (12, 10°) and names (a
     * capitalised word not at the start). Empty means every particular came from the facts.
     */
    fun check(line: String, facts: List<String>): List<String> {
        if (line.isBlank()) return listOf("(an empty line)")
        val hay = facts.joinToString(" ").lowercase()
        val bad = mutableListOf<String>()
        Regex("""\d{1,2}:\d{2}|\d+""").findAll(line).map { it.value }.distinct().forEach { if (it.lowercase() !in hay) bad += it }
        val words = Regex("""[\p{L}][\p{L}'’-]*""").findAll(line).toList()
        val common = setOf("I", "Today", "Tomorrow", "Now", "Rain", "Leave", "Sunset", "Late", "Carry", "Playing", "Paused", "Dry", "Quiet",
            "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        words.drop(1).map { it.value }.filter { it[0].isUpperCase() && it !in common }.distinct()
            .forEach { if (it.lowercase() !in hay) bad += it }
        return bad
    }
}
