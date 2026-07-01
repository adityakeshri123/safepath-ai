package ai.safepath.roadintelligence.web;

import ai.safepath.roadintelligence.domain.HazardType;
import ai.safepath.roadintelligence.web.dto.Hazard;
import ai.safepath.roadintelligence.web.dto.HazardCreatedResponse;
import ai.safepath.roadintelligence.web.dto.HazardListResponse;
import ai.safepath.roadintelligence.web.dto.HazardReportRequest;
import ai.safepath.roadintelligence.web.dto.HazardVoteResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Community hazard endpoints. See 04-api-spec.md §4.
 *
 * <p><b>Phase 0 MOCK:</b> returns canned hazards + created/vote confirmations matching the
 * contract.</p>
 */
@RestController
@RequestMapping("/api/v1/hazards")
public class HazardController {

    /**
     * {@code POST /api/v1/hazards} — submit a hazard report. Returns {@code 201}.
     *
     * <p>TODO Phase 1: persist to Postgres/PostGIS (dedupe on clientId) and return the real
     * generated id instead of a canned one.</p>
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public HazardCreatedResponse report(@Valid @RequestBody HazardReportRequest request) {
        return new HazardCreatedResponse("hz_1a2b3c", "active");
    }

    /**
     * {@code GET /api/v1/hazards} — active hazards in a viewport.
     *
     * @param bbox  {minLng},{minLat},{maxLng},{maxLat}
     * @param since ISO timestamp for offline-sync delta (optional)
     *
     * <p>TODO Phase 1: spatial query against the hazards table filtered by bbox + since
     * instead of returning canned hazards.</p>
     */
    @GetMapping
    public HazardListResponse list(
            @RequestParam(required = false) String bbox,
            @RequestParam(required = false) String since) {
        List<Hazard> hazards = List.of(
                new Hazard("hz_1", 12.97, 77.59, HazardType.WATERLOGGING, 4, "active"),
                new Hazard("hz_2", 12.9352, 77.6245, HazardType.POTHOLE, 2, "active")
        );
        return new HazardListResponse(hazards);
    }

    /**
     * {@code POST /api/v1/hazards/{id}/vote} — upvote/confirm a hazard (crowd validation).
     *
     * <p>TODO Phase 1: increment the vote count in the DB and re-evaluate status
     * (e.g. expire stale hazards) instead of returning a canned tally.</p>
     */
    @PostMapping("/{id}/vote")
    public HazardVoteResponse vote(@PathVariable String id) {
        return new HazardVoteResponse(id, 5, "active");
    }
}
