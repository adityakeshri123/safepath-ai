package ai.safepath.app.data

import ai.safepath.app.data.local.CachedRouteEntity
import ai.safepath.app.data.local.HeatmapCellDao
import ai.safepath.app.data.local.HeatmapCellEntity
import ai.safepath.app.data.local.PendingHazardDao
import ai.safepath.app.data.local.PendingHazardEntity
import ai.safepath.app.data.local.RouteCacheDao
import ai.safepath.app.data.local.SafePathDatabase
import android.content.Context
import com.google.android.gms.maps.model.LatLng
import com.google.gson.Gson
import com.google.maps.android.SphericalUtil
import kotlinx.coroutines.flow.Flow
import retrofit2.HttpException
import java.io.IOException

/**
 * Repository over [SafePathApi] + the Room offline cache ([SafePathDatabase], Phase 5).
 *
 * **The repository decides cache vs network; the ViewModel stays dumb.** The strategy for
 * every call is network-first (the backend owns scoring/routing/validation — cached data is
 * only ever a stale copy of its answers):
 *
 *  - **Heatmap** — on success the cells are upserted into Room with the response's
 *    `generatedAt`/`ttlSeconds`; on a *network* failure the cached cells are served instead,
 *    flagged stale once past their TTL (see [HeatmapResult]).
 *  - **Routes** — the last successful `/route/safe` response is kept (one row); on a network
 *    failure it is replayed only when the requested origin/destination are within
 *    [ROUTE_MATCH_METERS] of the cached trip (see [RouteResult]).
 *  - **Hazard reports** — a network failure enqueues the exact request body in an outbox
 *    (see [ReportOutcome]); [syncPendingHazards] flushes it once connectivity returns.
 *
 * Only [IOException] (no connectivity / host unreachable) triggers the cache. HTTP errors
 * (4xx/5xx) propagate — a live-but-unhappy backend is an error, not "offline".
 */
class RiskRepository(
    private val api: SafePathApi,
    private val heatmapDao: HeatmapCellDao,
    private val routeCacheDao: RouteCacheDao,
    private val pendingHazardDao: PendingHazardDao,
) {

    /** Convenience wiring used by the app: real API client + the on-device Room cache. */
    constructor(context: Context) : this(
        api = RetrofitClient.api,
        heatmapDao = SafePathDatabase.getInstance(context).heatmapCellDao(),
        routeCacheDao = SafePathDatabase.getInstance(context).routeCacheDao(),
        pendingHazardDao = SafePathDatabase.getInstance(context).pendingHazardDao(),
    )

    private val gson = Gson()

    // --- Heatmap (network-first, Room fallback) -------------------------------

    /**
     * Heatmap cells for the viewport, telling the caller where they came from.
     *
     * @param fromCache true when the network failed and Room served the cells.
     * @param stale true when any served cached cell is past its backend-declared TTL —
     *   the UI must show the "showing saved data" indicator (fresh cache is served silently).
     */
    data class HeatmapResult(
        val cells: List<HeatmapCell>,
        val fromCache: Boolean = false,
        val stale: Boolean = false,
    )

    /**
     * Heatmap cells for the given viewport. `time = null` => backend uses "now".
     *
     * Network-first; on success the cells are cached in Room (honouring the response's
     * `ttlSeconds`, anchored at its `generatedAt`). On a network failure the cached cells
     * are served instead — silently while un-expired, flagged [HeatmapResult.stale] once
     * past TTL. Throws only when the network failed AND the cache is empty.
     */
    suspend fun getHeatmap(
        minLng: Double,
        minLat: Double,
        maxLng: Double,
        maxLat: Double,
        time: String? = null,
    ): HeatmapResult {
        return try {
            val response = api.getHeatmap(
                bbox = bboxParam(minLng, minLat, maxLng, maxLat),
                time = time,
            )
            cacheHeatmap(response)
            HeatmapResult(cells = response.cells)
        } catch (e: IOException) {
            val cached = heatmapDao.getAll()
            if (cached.isEmpty()) throw e // nothing saved for this city yet
            val now = System.currentTimeMillis()
            HeatmapResult(
                cells = cached.map { it.toCell() },
                fromCache = true,
                stale = cached.any { it.isExpired(now) },
            )
        }
    }

    /** Upsert freshly fetched cells + evict anything older than [CACHE_PURGE_AFTER_MS]. */
    private suspend fun cacheHeatmap(response: HeatmapResponse) {
        val fetchedAt = parseIsoToEpochMs(response.generatedAt) ?: System.currentTimeMillis()
        val ttlSeconds = response.ttlSeconds ?: DEFAULT_TTL_SECONDS
        heatmapDao.upsertAll(
            response.cells.map { cell ->
                HeatmapCellEntity(
                    h3 = cell.h3,
                    riskScore = cell.riskScore,
                    riskLevel = cell.riskLevelRaw,
                    // `;`-join the top-N factor codes (backend's own representation); store
                    // null when empty so offline Gemma can explain this cell with real reasons.
                    // `orEmpty()`: Gson bypasses Kotlin defaults, so a backend that omits
                    // `factors` (e.g. pre-Route-A) leaves this null — guard it, don't NPE.
                    factors = cell.factors.orEmpty().joinToString(";").ifEmpty { null },
                    fetchedAtEpochMs = fetchedAt,
                    ttlSeconds = ttlSeconds,
                )
            },
        )
        heatmapDao.purgeOlderThan(System.currentTimeMillis() - CACHE_PURGE_AFTER_MS)
    }

    // --- Hazards in viewport (read; no offline cache — markers are best-effort) ---

    /** Active community hazards for the given viewport. */
    suspend fun getHazards(
        minLng: Double,
        minLat: Double,
        maxLng: Double,
        maxLat: Double,
        since: String? = null,
    ): HazardsResponse = api.getHazards(
        bbox = bboxParam(minLng, minLat, maxLng, maxLat),
        since = since,
    )

    // --- Score one point (no cache: callers fall back to the cached CELL's level) ---

    /**
     * Score a single point via `POST /api/v1/risk/score`. Returns the first [ScoreResult]
     * (the app scores one point at a time — the tapped cell or the driver's position) so
     * the UI has a `riskScore` + factor codes for Gemma to EXPLAIN.
     *
     * Not cached: when this fails offline, callers already hold the cached heatmap cell's
     * risk level/score and feed *that* to on-device Gemma (which needs no network at all).
     *
     * @param context optional live context (timestamp/weather/traffic); the backend fills
     *   gaps. Returns `null` if the backend returns no results.
     */
    suspend fun score(
        lat: Double,
        lng: Double,
        context: ScoreContext? = null,
        id: String? = null,
    ): ScoreResult? = api.score(
        ScoreRequest(
            points = listOf(ScorePoint(id = id, lat = lat, lng = lng)),
            context = context,
        ),
    ).results.firstOrNull()

    // --- Safer route (network-first, last-trip Room fallback) ------------------

    /**
     * Candidate routes for a trip, telling the caller whether they were replayed from the
     * offline cache ([fromCache]) — the UI then shows the "saved route" indicator.
     */
    data class RouteResult(
        val routes: List<RouteOption>,
        val fromCache: Boolean = false,
    )

    /**
     * Ask the backend for candidate routes between [origin] and [destination] via
     * `POST /api/v1/route/safe`. The backend returns fastest + safest with per-route risk
     * and a recommendation; the app only forwards the driver's [preference] and renders the
     * result — it does NO route scoring.
     *
     * The last successful response is cached (one trip). On a network failure it is
     * replayed only when both endpoints are within [ROUTE_MATCH_METERS] of the cached
     * trip's; otherwise the original [IOException] propagates so the UI can show a
     * friendly offline error.
     *
     * @param context optional live context (timestamp/weather); the backend fills gaps.
     */
    suspend fun safeRoute(
        origin: LatLng,
        destination: LatLng,
        preference: RoutePreference = RoutePreference.BALANCED,
        context: ScoreContext? = null,
    ): RouteResult {
        return try {
            val response = api.safeRoute(
                SafeRouteRequest(
                    origin = LatLngDto(origin.latitude, origin.longitude),
                    destination = LatLngDto(destination.latitude, destination.longitude),
                    context = context,
                    preference = preference.wire,
                ),
            )
            routeCacheDao.save(
                CachedRouteEntity(
                    originLat = origin.latitude,
                    originLng = origin.longitude,
                    destLat = destination.latitude,
                    destLng = destination.longitude,
                    preference = preference.wire,
                    responseJson = gson.toJson(response),
                    savedAtEpochMs = System.currentTimeMillis(),
                ),
            )
            RouteResult(routes = response.routes)
        } catch (e: IOException) {
            val cached = routeCacheDao.get() ?: throw e
            val sameTrip =
                distanceMeters(origin, LatLng(cached.originLat, cached.originLng)) <= ROUTE_MATCH_METERS &&
                    distanceMeters(destination, LatLng(cached.destLat, cached.destLng)) <= ROUTE_MATCH_METERS
            if (!sameTrip) throw e
            val response = gson.fromJson(cached.responseJson, SafeRouteResponse::class.java)
            RouteResult(routes = response.routes, fromCache = true)
        }
    }

    // --- Report a hazard (network-first, offline outbox) -----------------------

    /** What happened to a hazard report: sent live, or parked in the offline outbox. */
    sealed interface ReportOutcome {
        /** The backend accepted the report (`201` with the created hazard). */
        data class Submitted(val response: ReportHazardResponse) : ReportOutcome

        /** No network — the report is queued in Room and will sync when back online. */
        data object Queued : ReportOutcome
    }

    /**
     * Report a community hazard at [location] via `POST /api/v1/hazards`. The backend
     * validates the report and merges active hazards into nearby risk.
     *
     * On a network failure the exact request (with its original [reportedAt] and the
     * device [clientId] the backend dedupes on) is enqueued in the offline outbox and
     * [ReportOutcome.Queued] is returned. HTTP errors still propagate — the backend
     * actively rejecting a report is not an offline situation.
     */
    suspend fun reportHazard(
        location: LatLng,
        type: HazardType,
        description: String? = null,
        reportedAt: String? = null,
        clientId: String? = null,
    ): ReportOutcome {
        val request = ReportHazardRequest(
            lat = location.latitude,
            lng = location.longitude,
            type = type.wire,
            description = description?.trim()?.takeIf { it.isNotEmpty() },
            reportedAt = reportedAt,
            clientId = clientId,
        )
        return try {
            ReportOutcome.Submitted(api.postHazard(request))
        } catch (e: IOException) {
            pendingHazardDao.insert(
                PendingHazardEntity(
                    type = request.type,
                    description = request.description,
                    lat = request.lat,
                    lng = request.lng,
                    reportedAt = request.reportedAt,
                    clientId = request.clientId,
                ),
            )
            ReportOutcome.Queued
        }
    }

    /**
     * Flush the offline outbox: replay each queued report against `POST /hazards`, oldest
     * first. A report is removed once the backend accepts it; on a network failure the
     * loop stops (still offline — everything left stays queued for the next attempt); a
     * validation rejection (HTTP 4xx/5xx) drops that report so it can't poison the queue.
     * The backend dedupes replays via `clientId`.
     *
     * @return how many reports were successfully synced.
     */
    suspend fun syncPendingHazards(): Int {
        var synced = 0
        for (report in pendingHazardDao.getAll()) {
            try {
                api.postHazard(report.toRequest())
                pendingHazardDao.deleteById(report.id)
                synced++
            } catch (e: IOException) {
                break // still offline — retry the rest later
            } catch (e: HttpException) {
                pendingHazardDao.deleteById(report.id) // rejected — don't retry forever
            }
        }
        return synced
    }

    /** Live count of queued offline reports (drives the "N reports queued" indicator). */
    fun pendingHazardCount(): Flow<Int> = pendingHazardDao.observeCount()

    // --- Small helpers ---------------------------------------------------------

    /** Great-circle distance in metres (only used to match cache keys, not to route). */
    private fun distanceMeters(a: LatLng, b: LatLng): Double =
        SphericalUtil.computeDistanceBetween(a, b)

    /** Parse an ISO-8601 instant (the contract's `generatedAt`) to epoch millis, or null. */
    private fun parseIsoToEpochMs(iso: String?): Long? = iso?.let {
        runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
    }

    companion object {
        /** TTL used when the response omits `ttlSeconds` (mirrors the contract's example). */
        private const val DEFAULT_TTL_SECONDS = 900L

        /** Cached cells older than this are purged outright (cache hygiene, ~1 day). */
        private const val CACHE_PURGE_AFTER_MS = 24 * 60 * 60 * 1000L

        /**
         * A cached route is reused offline when the requested origin AND destination are
         * each within this many metres of the cached trip's ("a few hundred meters").
         */
        private const val ROUTE_MATCH_METERS = 300.0
    }
}
