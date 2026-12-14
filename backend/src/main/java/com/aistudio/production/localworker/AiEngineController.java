package com.aistudio.production.localworker;

import java.time.Instant;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.aistudio.security.CurrentActor;
import com.aistudio.shared.api.ApiId;

/** The AI engine mode and each AI's availability (V2-05C engine switch). */
@RestController
@RequestMapping("/api/v1/operating-worker/ai-engines")
class AiEngineController {
    private final AiEngines engines;

    AiEngineController(AiEngines engines) {
        this.engines = engines;
    }

    record ModeChange(@NotNull @Min(0) Integer version, @NotNull AiEngines.Mode mode) {}

    record Unavailable(@NotNull @Min(0) Integer version, @Size(max = 200) String note, Instant resetAt) {}

    record Restore(@NotNull @Min(0) Integer version) {}

    record RequestMode(@NotNull AiEngines.Mode mode) {}

    @GetMapping
    AiEngines.Overview overview() {
        CurrentActor.principal();
        return engines.overview();
    }

    @PostMapping("/default-mode")
    AiEngines.Overview setDefaultMode(@Valid @RequestBody ModeChange input) {
        return engines.setDefaultMode(CurrentActor.actor(), input.version(), input.mode());
    }

    @PostMapping("/{engine}/unavailable")
    AiEngines.Overview markUnavailable(@PathVariable @Pattern(regexp = "CLAUDE|CODEX") String engine,
            @Valid @RequestBody Unavailable input) {
        return engines.markUnavailable(CurrentActor.actor(), engine, input.version(), input.note(), input.resetAt());
    }

    @PostMapping("/{engine}/available")
    AiEngines.Overview restore(@PathVariable @Pattern(regexp = "CLAUDE|CODEX") String engine,
            @Valid @RequestBody Restore input) {
        return engines.restore(CurrentActor.actor(), engine, input.version());
    }

    @PostMapping("/requests/{id}/mode")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setRequestMode(@PathVariable @Pattern(regexp = ApiId.PATTERN) String id,
            @Valid @RequestBody RequestMode input) {
        engines.setRequestMode(CurrentActor.actor(), ApiId.parse("id", id), input.mode());
    }
}
