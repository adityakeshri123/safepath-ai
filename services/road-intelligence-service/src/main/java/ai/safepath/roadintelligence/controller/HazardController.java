package ai.safepath.roadintelligence.controller;

import ai.safepath.roadintelligence.dto.HazardCreatedResponse;
import ai.safepath.roadintelligence.dto.HazardListResponse;
import ai.safepath.roadintelligence.dto.HazardReportRequest;
import ai.safepath.roadintelligence.dto.HazardVoteResponse;
import ai.safepath.roadintelligence.service.HazardService;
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

/**
 * Community hazard endpoints. See 04-api-spec.md §4.
 *
 * <p>Thin controller: delegates to {@link HazardService}, which is backed by the hazard
 * repository so the mock is stateful (create → list → vote).</p>
 */
@RestController
@RequestMapping("/api/v1/hazards")
public class HazardController {

    private final HazardService hazardService;

    public HazardController(HazardService hazardService) {
        this.hazardService = hazardService;
    }

    /** {@code POST /api/v1/hazards} — submit a hazard report. Returns {@code 201}. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public HazardCreatedResponse report(@Valid @RequestBody HazardReportRequest request) {
        return hazardService.report(request);
    }

    /**
     * {@code GET /api/v1/hazards} — active hazards in a viewport.
     *
     * @param bbox  {minLng},{minLat},{maxLng},{maxLat}
     * @param since ISO timestamp for offline-sync delta (optional)
     */
    @GetMapping
    public HazardListResponse list(
            @RequestParam(required = false) String bbox,
            @RequestParam(required = false) String since) {
        return hazardService.list(bbox, since);
    }

    /** {@code POST /api/v1/hazards/{id}/vote} — upvote/confirm a hazard (crowd validation). */
    @PostMapping("/{id}/vote")
    public HazardVoteResponse vote(@PathVariable String id) {
        return hazardService.vote(id);
    }
}
