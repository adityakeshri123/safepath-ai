package ai.safepath.app.ai

import android.content.Context
import android.util.Log
import ai.safepath.app.data.RiskLevel
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInference.LlmInferenceOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * On-device natural-language explainer backed by **Gemma 4 E2B** via MediaPipe
 * **LLM Inference** (`com.google.mediapipe:tasks-genai`).
 *
 * ## The one rule: Gemma EXPLAINS, it never predicts.
 * The numeric `riskScore` / `riskLevel` and the `factors` (a fixed-vocabulary set of SHAP
 * codes) always come from the backend `POST /api/v1/risk/score`. Gemma only turns those
 * structured inputs into a short spoken-friendly warning or answers a free-form driver
 * question over that same context. It is never asked to compute or guess a score.
 *
 * ## Graceful fallback (demo-safe)
 * The Gemma `.task` bundle is large and is **not** shipped in the APK — it is pushed to the
 * device (see the app README). If the model file is absent, or MediaPipe fails to load it
 * (unsupported device, OOM, corrupt file), [explain] returns a clean TEMPLATE sentence
 * built from the same factors, so the whole feature still works without the model. Every
 * path is logged so a demo operator can see which brain answered.
 *
 * ## Threading
 * `LlmInference` load + `generateResponse` are blocking; all model work runs on
 * [Dispatchers.Default] and is serialised with a [Mutex] (a single `LlmInference` instance
 * is not safe for concurrent generation). Callers use the suspend API.
 *
 * ## Lifecycle
 * The model is loaded lazily on first use and cached. Call [close] (e.g. from
 * `Application.onTerminate` or when the AI feature is torn down) to free native resources.
 */
class GemmaExplainer(
    private val appContext: Context,
    /**
     * Ordered candidate paths for the Gemma `.task` bundle. The first that exists wins.
     * Defaults cover the two common demo setups:
     *  1. app-private files dir (`filesDir/gemma.task`) — copy via the app or `adb`, and
     *  2. `/data/local/tmp/gemma.task` — the quick `adb push` location used in dev.
     */
    private val candidateModelPaths: List<String> = defaultModelPaths(appContext),
) {

    /** Result of an explanation, tagging which "brain" produced the text (for logging/UX). */
    enum class Source { GEMMA, TEMPLATE }

    data class Explanation(val text: String, val source: Source)

    // Guards model load + generation; a single LlmInference must not generate concurrently.
    private val mutex = Mutex()

    // Lazily-created engine. `null` until first load; after a failed load we set
    // [loadFailed] so we don't retry (and thrash) on every call.
    @Volatile private var llm: LlmInference? = null
    @Volatile private var loadFailed = false

    /**
     * The editable co-pilot "system prompt" (`assets/gemma_copilot_rules.md`), loaded once
     * and prepended to every generation so Gemma has a consistent persona + output contract
     * (15–20 words, factor-aware, never reads numbers). Falls back to a built-in copy
     * if the asset is missing — edit the .md to tune the summaries without recompiling.
     */
    private val copilotRules: String by lazy { loadCopilotRules(appContext) }

    /** True once a model file has been located AND loaded successfully. */
    val isModelAvailable: Boolean get() = llm != null

    /**
     * Explain a backend risk result in one short, spoken-friendly sentence with brief
     * advice. Builds a **stable** prompt from the fixed-vocabulary factors so Gemma's
     * output stays consistent across runs, then clamps it to [MAX_WORDS]. Never throws —
     * on any failure it returns the TEMPLATE fallback.
     *
     * @param riskScore backend score (0–10), display/context only — echoed, never recomputed.
     * @param riskLevel backend level (low | medium | high).
     * @param factors human-readable factor labels (see `ScoreResult.factorLabels()`).
     */
    suspend fun explain(
        riskScore: Double,
        riskLevel: RiskLevel,
        factors: List<String>,
    ): Explanation {
        val prompt = buildExplainPrompt(copilotRules, riskScore, riskLevel, factors)
        val generated = generate(prompt)
        return if (generated != null) {
            Log.i(TAG, "explain() answered by GEMMA")
            Explanation(clampWords(generated, MAX_WORDS), Source.GEMMA)
        } else {
            Log.i(TAG, "explain() answered by TEMPLATE fallback")
            Explanation(clampWords(templateExplanation(riskLevel, factors), MAX_WORDS), Source.TEMPLATE)
        }
    }

    /**
     * Answer a free-form driver [question] ("Is this safe at night with kids?") grounded
     * in the current risk [contextSummary] (a short human string the caller assembles from
     * the backend score + factors). Gemma answers only from that context; it does not fetch
     * or invent a score. Falls back to a template pointer when the model is unavailable.
     */
    suspend fun ask(question: String, contextSummary: String): Explanation {
        val prompt = buildAskPrompt(copilotRules, question, contextSummary)
        val generated = generate(prompt)
        return if (generated != null) {
            Log.i(TAG, "ask() answered by GEMMA")
            Explanation(clampWords(generated, MAX_WORDS), Source.GEMMA)
        } else {
            Log.i(TAG, "ask() answered by TEMPLATE fallback")
            Explanation(templateAnswer(contextSummary), Source.TEMPLATE)
        }
    }

    /** Free native model resources. Safe to call multiple times. */
    fun close() {
        runCatching { llm?.close() }
            .onFailure { Log.w(TAG, "Error closing LlmInference", it) }
        llm = null
    }

    // --- Model plumbing ------------------------------------------------------

    /**
     * Run [prompt] through Gemma, loading the model on first use. Returns the trimmed
     * response, or `null` if the model is unavailable or generation failed (caller then
     * uses the template). Runs off the main thread and serialised via [mutex].
     */
    private suspend fun generate(prompt: String): String? = withContext(Dispatchers.Default) {
        mutex.withLock {
            val engine = ensureLoaded() ?: return@withContext null
            runCatching { engine.generateResponse(prompt) }
                .map { it.trim() }
                .onFailure { Log.e(TAG, "Gemma generateResponse failed; using fallback", it) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        }
    }

    /** Load the engine once. Must be called while holding [mutex]. */
    private fun ensureLoaded(): LlmInference? {
        llm?.let { return it }
        if (loadFailed) return null

        val modelPath = candidateModelPaths.firstOrNull { path ->
            runCatching { File(path).exists() }.getOrDefault(false)
        }
        if (modelPath == null) {
            Log.w(
                TAG,
                "No Gemma model found in ${candidateModelPaths.joinToString()}. " +
                    "Using TEMPLATE fallback. Push the .task bundle (see README).",
            )
            loadFailed = true
            return null
        }

        return runCatching {
            Log.i(TAG, "Loading Gemma model from $modelPath")
            val options = LlmInferenceOptions.builder()
                .setModelPath(modelPath)
                // Small budget: prompts are tiny and we want one short sentence, fast.
                .setMaxTokens(MAX_TOKENS)
                // Cap sampling breadth for stable, deterministic-ish warnings.
                .setMaxTopK(MAX_TOP_K)
                .build()
            LlmInference.createFromOptions(appContext, options).also {
                llm = it
                Log.i(TAG, "Gemma model loaded from $modelPath")
            }
        }.onFailure {
            Log.e(TAG, "Failed to load Gemma from $modelPath; using TEMPLATE fallback", it)
            loadFailed = true
        }.getOrNull()
    }

    companion object {
        private const val TAG = "GemmaExplainer"

        /** File name of the pushed model bundle (`adb push gemma.task ...`). */
        const val MODEL_FILE_NAME = "gemma.task"

        /** Editable co-pilot rules ("system prompt") bundled in the APK assets. */
        const val RULES_ASSET = "gemma_copilot_rules.md"

        /**
         * Total input+output token budget. Bumped from 512 to fit the co-pilot rules prompt
         * (a few hundred tokens) plus the backend context — the reply itself stays ≤3 lines.
         */
        private const val MAX_TOKENS = 1024

        /** Upper bound on top-k sampling for stable phrasing. */
        private const val MAX_TOP_K = 40

        /**
         * Hard word cap on the SPOKEN/displayed explanation. The prompt already asks for
         * 15–20 words, but small on-device models routinely overrun a soft limit, so
         * [clampWords] enforces this ceiling on the actual Gemma output as a safety net.
         * Public so the same ceiling can be re-applied to previously-cached wording
         * (see [ExplanationStore]) — old long text is shortened on read, not just on write.
         */
        const val MAX_WORDS = 20

        /**
         * Default lookup order for the model bundle:
         *  1. `filesDir/gemma.task`   — app-private, survives reinstall-free updates.
         *  2. `/data/local/tmp/gemma.task` — the quick `adb push` dev location.
         */
        fun defaultModelPaths(context: Context): List<String> = listOf(
            File(context.filesDir, MODEL_FILE_NAME).absolutePath,
            "/data/local/tmp/$MODEL_FILE_NAME",
        )

        /**
         * Load the co-pilot rules from `assets/[RULES_ASSET]`; fall back to [DEFAULT_COPILOT_RULES]
         * if the asset is missing/unreadable so generation always has a persona to follow.
         */
        private fun loadCopilotRules(context: Context): String =
            runCatching {
                context.assets.open(RULES_ASSET).bufferedReader().use { it.readText() }.trim()
            }.getOrElse {
                Log.w(TAG, "Co-pilot rules asset '$RULES_ASSET' unavailable; using built-in copy", it)
                DEFAULT_COPILOT_RULES
            }

        /** Compact built-in fallback for the rules asset (keeps the same output contract). */
        private val DEFAULT_COPILOT_RULES: String = """
            You are SafePath, a calm in-car road-safety co-pilot speaking to a moving driver.
            You explain the backend's risk assessment — never invent or change the level, score, or factors.
            Rules: 15–20 words total, one or two very short sentences — never longer; start directly with the risk,
            no "okay"/"let's be clear"/preamble; never say numbers, scores, or codes; name only the top 1–2 factors;
            lead with the risk level in plain words, then the main reason, then one concrete action; calm, never alarmist.
        """.trimIndent()

        // --- Prompt builders (stable, fixed shape) ---------------------------

        /**
         * Explain prompt = the editable co-pilot [rules] (persona + output contract) followed
         * by the backend's assessment fed in as structured context (level + severity + the
         * factors). The rules cap the reply length and forbid reading the number.
         */
        fun buildExplainPrompt(
            rules: String,
            riskScore: Double,
            riskLevel: RiskLevel,
            factors: List<String>,
        ): String = buildString {
            append(rules.trim())
            append("\n\n--- Road ahead — backend assessment (already final; explain it) ---\n")
            append("Risk level: ${riskLevel.wire()}\n")
            append("Severity (internal only — never say this number): ${"%.1f".format(riskScore)}/10\n")
            append("Contributing factors: ${factorsText(factors)}\n")
            append("\nGive the driver the spoken heads-up now, following the rules (15–20 words, start directly with the risk).")
        }

        /** Free-form Q&A prompt: same [rules], grounded strictly in the supplied risk context. */
        fun buildAskPrompt(rules: String, question: String, contextSummary: String): String =
            buildString {
                append(rules.trim())
                append("\n\n--- Current risk context ---\n")
                append(contextSummary)
                append("\n\nDriver's question: ${question.trim()}\n")
                append("Answer using ONLY this context, following the rules above (15–20 words, start directly with the answer).")
            }

        // --- Template fallbacks (used when the model is absent) --------------

        /** Deterministic one-liner built from the same factors — no model required. */
        fun templateExplanation(riskLevel: RiskLevel, factors: List<String>): String {
            val advice = when (riskLevel) {
                RiskLevel.HIGH -> "Slow down and stay alert"
                RiskLevel.MEDIUM -> "Drive with caution"
                RiskLevel.LOW -> "Stay aware"
                RiskLevel.UNKNOWN -> "Stay alert"
            }
            val lead = when (riskLevel) {
                RiskLevel.HIGH -> "High-risk road ahead"
                RiskLevel.MEDIUM -> "Caution — moderate-risk road ahead"
                RiskLevel.LOW -> "Low-risk road ahead"
                RiskLevel.UNKNOWN -> "Risk ahead"
            }
            val because = factors.filter { it.isNotBlank() }
                .let { if (it.isEmpty()) "" else " due to ${joinNaturally(it)}" }
            return "$lead$because. $advice."
        }

        /** Fallback answer when we can't run the model — points at the known factors. */
        fun templateAnswer(contextSummary: String): String =
            "Based on current conditions ($contextSummary), stay cautious and adjust " +
                "your speed. Ask again once the on-device assistant is available for a " +
                "detailed answer."

        // --- Small text helpers ----------------------------------------------

        /**
         * Enforce the spoken-length ceiling on model output. Prefers a clean sentence
         * boundary: keeps whole sentences while the running word count stays within
         * [maxWords]. If even the first sentence is too long (the model ran on without
         * punctuation), it hard-truncates to [maxWords] words and re-terminates with a
         * period. Collapses whitespace/newlines so the sheet + TTS get one tidy line.
         */
        fun clampWords(text: String, maxWords: Int): String {
            val normalized = stripLeadingFiller(text.replace(Regex("\\s+"), " ").trim())
            if (normalized.isEmpty()) return normalized
            if (normalized.split(' ').size <= maxWords) return normalized

            // Keep as many whole sentences as fit within the budget.
            val sentences = Regex("[^.!?]+[.!?]?").findAll(normalized).map { it.value.trim() }
                .filter { it.isNotEmpty() }.toList()
            val kept = StringBuilder()
            var words = 0
            for (sentence in sentences) {
                val n = sentence.split(' ').size
                if (words > 0 && words + n > maxWords) break
                if (kept.isNotEmpty()) kept.append(' ')
                kept.append(sentence)
                words += n
                if (words >= maxWords) break
            }
            if (kept.isNotEmpty() && words <= maxWords) return kept.toString()

            // First sentence alone overran — hard cut at the word boundary.
            val truncated = normalized.split(' ').take(maxWords).joinToString(" ")
                .trimEnd(',', ';', ':', '—', '-', ' ')
            return if (truncated.endsWith('.') || truncated.endsWith('!') || truncated.endsWith('?')) {
                truncated
            } else {
                "$truncated."
            }
        }

        /**
         * Leading conversational filler small models like to open with ("Okay driver, …",
         * "Alright, so …", "Well, look …"). We ask the prompt not to, but strip it here too
         * so the sheet + TTS start directly on the risk. Removes up to a few stacked openers
         * plus a leading "driver" vocative, then re-capitalises. No-op if stripping would
         * leave too little text (guards against eating a genuinely short sentence).
         */
        private val LEADING_FILLER = Regex(
            "^(?:(?:okay|ok|alright|all right|well|so|now|right|look|listen|hey|hi|hello|" +
                "um+|uh+|erm|driver)[\\s,.:;'’—–-]+){1,4}",
            RegexOption.IGNORE_CASE,
        )

        private fun stripLeadingFiller(text: String): String {
            val stripped = text.replaceFirst(LEADING_FILLER, "").trim()
            if (stripped.length < 8 || stripped.split(' ').size < 3) return text
            return stripped.replaceFirstChar { it.uppercase() }
        }

        private fun factorsText(factors: List<String>): String {
            val clean = factors.filter { it.isNotBlank() }
            return if (clean.isEmpty()) "general road conditions" else clean.joinToString(", ")
        }

        /** "a, b and c" — natural-language list join for the template. */
        private fun joinNaturally(items: List<String>): String = when (items.size) {
            0 -> ""
            1 -> items[0].lowercase()
            else -> items.dropLast(1).joinToString(", ") { it.lowercase() } +
                " and ${items.last().lowercase()}"
        }

        /** Wire form of the level for the prompt (low | medium | high). */
        private fun RiskLevel.wire(): String = when (this) {
            RiskLevel.LOW -> "low"
            RiskLevel.MEDIUM -> "medium"
            RiskLevel.HIGH -> "high"
            RiskLevel.UNKNOWN -> "unknown"
        }
    }
}
