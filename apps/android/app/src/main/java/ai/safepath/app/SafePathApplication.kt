package ai.safepath.app

import android.app.Application

/**
 * Application entry point.
 *
 * Deliberately empty: every heavyweight dependency is built lazily where it's owned —
 * the Retrofit client ([ai.safepath.app.data.RetrofitClient]) on first API call, the Room
 * offline cache ([ai.safepath.app.data.local.SafePathDatabase]) on first repository use,
 * and the on-device Gemma model ([ai.safepath.app.ai.GemmaExplainer]) on first explanation.
 * That keeps cold start fast and avoids duplicating wiring here.
 */
class SafePathApplication : Application()
