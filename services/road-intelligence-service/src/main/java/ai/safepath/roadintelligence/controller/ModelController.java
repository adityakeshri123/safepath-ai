package ai.safepath.roadintelligence.controller;

import ai.safepath.roadintelligence.dto.ModelInfoResponse;
import ai.safepath.roadintelligence.service.ModelService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Model transparency endpoint for the dashboard / demo. See 04-api-spec.md.
 *
 * <p>Thin controller: delegates to {@link ModelService}. All logic lives there.</p>
 */
@RestController
@RequestMapping("/api/v1/model")
public class ModelController {

    private final ModelService modelService;

    public ModelController(ModelService modelService) {
        this.modelService = modelService;
    }

    /** {@code GET /api/v1/model/info} — model version + validation metrics (MAE, band accuracy, AUC). */
    @GetMapping("/info")
    public ModelInfoResponse info() {
        return modelService.modelInfo();
    }
}
