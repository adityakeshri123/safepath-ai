package ai.safepath.app

import android.app.Application

/**
 * Application entry point.
 *
 * Phase 0: nothing to initialize yet.
 *
 * TODO(Phase 1): initialize the network client (Retrofit → Spring /api/v1 only),
 *   the Room database (offline risk-tile / route cache), and dependency wiring.
 * TODO(Phase 2): warm up / lazily load the on-device Gemma 3 1B model
 *   (MediaPipe LLM Inference) so the "Ask AI" / "why?" feature works offline.
 */
class SafePathApplication : Application()
