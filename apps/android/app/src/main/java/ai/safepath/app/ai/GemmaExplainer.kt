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
 * On-device natural-language explainer backed by **Gemma 3 1B** via MediaPipe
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

    /** True once a model file has been located AND loaded successfully. */
    val isModelAvailable: Boolean get() = llm != null

    /**
     * Explain a backend risk result in one short, spoken-friendly sentence with brief
     * advice. Builds a **stable** prompt from the fixed-vocabulary factors so Gemma's
     * output stays consistent across runs. Never throws — on any failure it returns the
     * TEMPLATE fallback.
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
        val prompt = buildExplainPrompt(riskLevel, factors)
        val generated = generate(prompt)
        return if (generated != null) {
            Log.i(TAG, "explain() answered by GEMMA")
            Explanation(generated, Source.GEMMA)
        } else {
            Log.i(TAG, "explain() answered by TEMPLATE fallback")
            Explanation(templateExplanation(riskLevel, factors), Source.TEMPLATE)
        }
    }

    /**
     * Answer a free-form driver [question] ("Is this safe at night with kids?") grounded
     * in the current risk [contextSummary] (a short human string the caller assembles from
     * the backend score + factors). Gemma answers only from that context; it does not fetch
     * or invent a score. Falls back to a template pointer when the model is unavailable.
     */
    suspend fun ask(question: String, contextSummary: String): Explanation {
        val prompt = buildAskPrompt(question, contextSummary)
        val generated = generate(prompt)
        return if (generated != null) {
            Log.i(TAG, "ask() answered by GEMMA")
            Explanation(generated, Source.GEMMA)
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

        /** Total input+output token budget — small: prompts are short, output is one line. */
        private const val MAX_TOKENS = 512

        /** Upper bound on top-k sampling for stable phrasing. */
        private const val MAX_TOP_K = 40

        /**
         * Default lookup order for the model bundle:
         *  1. `filesDir/gemma.task`   — app-private, survives reinstall-free updates.
         *  2. `/data/local/tmp/gemma.task` — the quick `adb push` dev location.
         */
        fun defaultModelPaths(context: Context): List<String> = listOf(
            File(context.filesDir, MODEL_FILE_NAME).absolutePath,
            "/data/local/tmp/$MODEL_FILE_NAME",
        )

        // --- Prompt builders (stable, fixed shape) ---------------------------

        /**
         * Stable explain prompt. Keeping the shape fixed (and factors from a fixed
         * vocabulary) means Gemma's phrasing stays consistent run-to-run.
         */
        fun buildExplainPrompt(riskLevel: RiskLevel, factors: List<String>): String {
            val factorText = factorsText(factors)
            return "You are a road-safety co-pilot for a driver. " +
                "Warn the driver in ONE short sentence and give brief advice. " +
                "Do not mention numbers or scores. " +
                "Risk level: ${riskLevel.wire()}. " +
                "Contributing factors: $factorText."
        }

        /** Free-form Q&A prompt, grounded strictly in the supplied risk context. */
        fun buildAskPrompt(question: String, contextSummary: String): String =
            "You are a road-safety co-pilot for a driver. Answer the driver's question " +
                "in one or two short sentences, using ONLY the risk context provided. " +
                "Be practical and calm. Do not invent a numeric score.\n" +
                "Risk context: $contextSummary\n" +
                "Driver question: ${question.trim()}"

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
