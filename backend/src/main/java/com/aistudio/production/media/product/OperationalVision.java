package com.aistudio.production.media.product;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.aistudio.production.contract.MediaProcessRunner.Purpose;
import com.aistudio.production.contract.MediaProcessRunner.Scratch;
import com.aistudio.production.contract.MediaStageWork.Context;
import com.aistudio.production.contract.MediaStore.Role;
import com.aistudio.production.contract.ProductionSpec.Shot;
import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.cost.EffectAttemptService.Adopted;
import com.aistudio.production.localworker.VisionTasks;

/** Media input preparation for the existing protected, separately approved Codex Worker. */
@Component
final class OperationalVision {
    private final VisionTasks tasks;
    private final CharacterReferences references;
    private final AttemptMedia media;
    private final StageSupport support;

    OperationalVision(VisionTasks tasks, CharacterReferences references, AttemptMedia media, StageSupport support) {
        this.tasks = tasks;
        this.references = references;
        this.media = media;
        this.support = support;
    }

    boolean ready(Context context) {
        return tasks.ready(context.owner().requestId());
    }

    VisionTasks.Review shot(Context context, VisionQuality.Input input, Shot shot, Adopted result,
            Adopted startImage, long policy) throws IOException {
        List<VisionTasks.Image> images = new ArrayList<>();
        for (var ref : input.references()) {
            images.add(new VisionTasks.Image(references.read(ref), null));
        }
        boolean image = input.kind() == VisionQuality.Kind.IMAGE;
        Role role = image ? Role.NORMALIZED_IMAGE : Role.NORMALIZED_VIDEO;
        byte[] candidate = media.read(context, ProductionStage.IMAGE, result, role);
        if (!input.mediaSha256().equals(FixtureCatalog.sha256(candidate))) {
            throw MediaFailure.blocked("MEDIA_INPUT_INTEGRITY", "Vision candidate does not match the accepted asset");
        }
        if (image) {
            images.add(new VisionTasks.Image(candidate, null));
        } else {
            byte[] start = media.read(context, ProductionStage.IMAGE, startImage, Role.NORMALIZED_IMAGE);
            if (!input.predecessorSha256().equals(FixtureCatalog.sha256(start))) {
                throw MediaFailure.blocked("MEDIA_INPUT_INTEGRITY", "Vision starting image differs");
            }
            images.add(new VisionTasks.Image(start, null));
            var tools = MediaTools.open(support.runner(), new Scratch(context.owner().requestId(), result.itemId(),
                    context.attemptNo()), context.cancelled());
            tools.write("vision.mp4", candidate);
            images.addAll(frames(tools, "vision.mp4", media.frames(context, result)));
        }
        var checks = checks(image, !shot.characters().isEmpty());
        var pending = image ? List.<String>of() : List.of("CONTINUOUS_MOTION", "AUDIO", "UNSAMPLED_FRAMES");
        String originalSha = media.stored(context, ProductionStage.IMAGE, result.target(),
                image ? Role.SOURCE_IMAGE : Role.SOURCE_VIDEO).identity().sha256();
        var animation = media.animation(context);
        String prompt = animation == null ? (image ? NanoBananaSceneImages.prompt(shot) : shot.videoPrompt())
                : animation.prompt(shot, image);
        return tasks.request(context, input.kind().name(), input.mediaSha256(), checks, pending,
                Map.of("identity", input, "approvedShot", shot, "policyGeneration", policy,
                        "supplierOriginalSha256", originalSha,
                        "generationPrompt", prompt,
                        "mediaOperationId", result.operationId(), "referenceAttachmentCount", input.references().size()),
                images);
    }

    /**
     * The named checks of a shot. A shot without a character has no reference to compare against, so it is judged on
     * the scene, objects, composition and generation quality only (2026-12-10); a character shot keeps every check.
     */
    static List<String> checks(boolean image, boolean character) {
        if (image) {
            return character ? List.of("CHARACTER_IDENTITY", "SCENE_MATCH", "DEFORMATION", "TEXT_OR_LOGOS", "COMPOSITION")
                    : List.of("SCENE_MATCH", "DEFORMATION", "TEXT_OR_LOGOS", "COMPOSITION");
        }
        return character ? List.of("START_IMAGE_MATCH", "CHARACTER_CONSISTENCY", "SAMPLED_ACTION", "SAMPLED_ARTIFACTS")
                : List.of("START_IMAGE_MATCH", "SAMPLED_ACTION", "SAMPLED_ARTIFACTS");
    }

    VisionTasks.Review finalVideo(Context context, MediaTools tools, String mediaSha256, int frameCount,
            Map<String, Object> evidence) throws IOException {
        if (!mediaSha256.equals(FixtureCatalog.sha256(tools.read(RealComposer.OUTPUT, 100L * 1024 * 1024)))) {
            throw MediaFailure.blocked("MEDIA_INPUT_INTEGRITY", "Final Vision input differs");
        }
        return tasks.request(context, "FINAL", mediaSha256,
                List.of("SAMPLED_SCRIPT_MATCH", "SAMPLED_COMPOSITION", "SAMPLED_VISUAL_ARTIFACTS"),
                List.of("CONTINUOUS_MOTION", "AUDIO", "LIP_SYNC", "UNSAMPLED_FRAMES"),
                evidence, frames(tools, RealComposer.OUTPUT, frameCount));
    }

    static List<VisionTasks.Image> frames(MediaTools tools, String input, int frameCount) {
        if (frameCount < 4) {
            throw MediaFailure.blocked("MEDIA_VISION_INPUT_INVALID", "Video is too short to sample");
        }
        var sampled = new ArrayList<Integer>();
        int count = Math.min(6, frameCount / 2);
        for (int i = 0; i < count; i++) {
            sampled.add((frameCount - 1) * i / (count - 1));
            tools.delete("vision-%02d.jpg".formatted(i));
        }
        String select = sampled.stream().map(frame -> "eq(n," + frame + ")")
                .collect(java.util.stream.Collectors.joining("+"));
        tools.ffmpeg(Purpose.DECODE_QC, List.of("-hide_banner", "-v", "error", "-i", input, "-map", "0:v:0",
                "-vf", "setpts=PTS-STARTPTS,fps=30,select='" + select + "',scale=-2:640:flags=lanczos",
                "-fps_mode", "passthrough", "-q:v", "3", "-start_number", "0", "vision-%02d.jpg"));
        var images = new ArrayList<VisionTasks.Image>();
        for (int i = 0; i < count; i++) {
            images.add(new VisionTasks.Image(tools.read("vision-%02d.jpg".formatted(i), 1024 * 1024),
                    AttemptRender.ms(sampled.get(i))));
        }
        return List.copyOf(images);
    }
}
