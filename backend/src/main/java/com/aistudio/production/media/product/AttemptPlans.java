package com.aistudio.production.media.product;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.PlanningJson;
import com.aistudio.production.contract.ProductionPlanning;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.contract.RealMediaProfile;
import com.aistudio.production.media.storage.MediaProfileMapper;
import com.aistudio.production.planning.PlanningResultMapper;

import tools.jackson.databind.json.JsonMapper;

/** The adopted script and specification of a request with the references frozen into its profile. */
@Component
public class AttemptPlans implements AttemptMediaWork.Plans {
    private final PlanningResultMapper planning;
    private final MediaProfileMapper profiles;
    private final JsonMapper json;
    private final int margin;

    AttemptPlans(PlanningResultMapper planning, MediaProfileMapper profiles, JsonMapper json,
            @Value("${ai-studio.production.media.bucket-margin-frames:0}") int margin) {
        this.planning = planning;
        this.profiles = profiles;
        this.json = json;
        this.margin = margin;
    }

    @Override
    public AttemptMediaWork.Plan load(long requestId) {
        RealMediaProfile profile = profile(requestId);
        var script = accepted(requestId, ProductionStage.SCRIPT);
        var scenes = accepted(requestId, ProductionStage.SCENES);
        var spec = json.readValue(scenes.bodyJson(), ProductionPlanning.SpecScenes.class).spec();
        if (spec == null) {
            throw MediaFailure.blocked("MEDIA_PLAN_INCOMPLETE", "The request has no production specification");
        }
        var expert = profile.prompts() == null ? null : profile.prompts().expertPrompts();
        boolean expertReviewed = expert != null
                && com.aistudio.production.content.ExpertPrompts.expertReviewed(expert.version());
        return new AttemptMediaWork.Plan(json.readValue(script.bodyJson(), ProductionPlanning.Script.class),
                script.bodyHash(), spec, PlanningJson.encode(spec).hash(),
                profile.references() == null ? List.of() : profile.references(), margin, expertReviewed);
    }

    RealMediaProfile profile(long requestId) {
        var profile = profiles.find(requestId);
        if (profile == null || !PlanningJson.matches(profile.json(), profile.hash())) {
            throw MediaFailure.blocked("MEDIA_PROFILE_INTEGRITY", "The frozen request profile is unavailable");
        }
        return json.readValue(profile.json(), RealMediaProfile.class);
    }

    private PlanningResultMapper.Applied accepted(long requestId, ProductionStage stage) {
        var result = planning.accepted(requestId, stage);
        if (result == null || !PlanningJson.matches(result.bodyJson(), result.bodyHash())
                || json.readValue(result.validationJson(), ProductionPlanning.Validation.class).blocked()) {
            throw MediaFailure.blocked("MEDIA_PLANNING_MISMATCH", "The adopted " + stage + " result is unavailable");
        }
        return result;
    }
}
