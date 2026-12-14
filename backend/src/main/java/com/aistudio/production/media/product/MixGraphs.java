package com.aistudio.production.media.product;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.aistudio.production.contract.DynamicScenePlan.Category;

/**
 * Fixed audio templates for the real-media mix. Input 0 is the whole-script narration (48 kHz mono PCM); each
 * further input is one placed library sound, in cue order. Beds (BGM, ambience) fade in and out over
 * {@link #BED_FADE_MS}; a bed is extended by that overlap so the next scene's bed crossfades with it. Beds are
 * ducked under the narration by sidechain compression and muted inside intentional silence windows. Effects are
 * placed at sample offsets. A limiter keeps the pre-normalisation mix out of clipping; the two-pass loudnorm of the
 * shared render step then sets the programme loudness and true peak.
 */
final class MixGraphs {
    static final int RATE = 48_000;
    static final int BED_FADE_MS = 800;
    static final int SILENCE_RAMP_MS = 150;

    /**
     * One input of the mix: a placed cue with its resolved sample range. {@code offsetSamples} is where the used part
     * starts inside the file (V2-05C edit plans); {@code fadeMs} below 0 keeps the default fades.
     */
    record Layer(Category category, long startSample, long lengthSamples, double gainDb, long offsetSamples,
            int fadeMs, long loopSamples, long loopPhase) {
        Layer(Category category, long startSample, long lengthSamples, double gainDb, long offsetSamples, int fadeMs) {
            this(category, startSample, lengthSamples, gainDb, offsetSamples, fadeMs, 0, 0);
        }

        Layer(Category category, long startSample, long lengthSamples, double gainDb) {
            this(category, startSample, lengthSamples, gainDb, 0, -1);
        }

        boolean bed() {
            return category == Category.BGM || category == Category.AMBIENCE;
        }
    }

    record Silence(long startSample, long lengthSamples) {}

    private MixGraphs() {}

    static String mix(long totalSamples, List<Layer> layers, List<Silence> silences) {
        return mix(totalSamples, layers, silences, false);
    }

    static String mix(long totalSamples, List<Layer> layers, List<Silence> silences, boolean strongDucking) {
        if (totalSamples < RATE || totalSamples > 181L * RATE) { // each pipeline's own QC bounds the delivered length
            throw MediaFailure.blocked("MEDIA_MIX_INVALID", "Mix length is out of range");
        }
        StringBuilder g = new StringBuilder();
        g.append("[0:a]aformat=sample_fmts=fltp:sample_rates=48000:channel_layouts=mono,apad=whole_len=").append(totalSamples)
                .append(",atrim=end_sample=").append(totalSamples).append(",pan=stereo|c0=c0|c1=c0");
        boolean beds = layers.stream().anyMatch(Layer::bed);
        g.append(beds ? ",asplit=2[narr][key];\n" : "[narr];\n");
        List<String> bedLabels = new ArrayList<>();
        List<String> fxLabels = new ArrayList<>();
        for (int i = 0; i < layers.size(); i++) {
            Layer layer = layers.get(i);
            if (layer.startSample() < 0 || layer.lengthSamples() < 1 || layer.startSample() >= totalSamples) {
                throw MediaFailure.blocked("MEDIA_MIX_INVALID", "Cue is outside the mix");
            }
            long length = Math.min(layer.lengthSamples(), totalSamples - layer.startSample());
            String label = (layer.bed() ? "b" : "e") + i;
            if (layer.offsetSamples() < 0) {
                throw MediaFailure.blocked("MEDIA_MIX_INVALID", "Cue offset is negative");
            }
            g.append("[").append(i + 1).append(":a]aformat=sample_fmts=fltp:sample_rates=48000:channel_layouts=stereo,");
            if (layer.loopSamples() > 0) {
                g.append("atrim=start_sample=").append(layer.offsetSamples()).append(":end_sample=")
                        .append(layer.offsetSamples() + layer.loopSamples()).append(",asetpts=PTS-STARTPTS")
                        .append(",aloop=loop=-1:size=").append(layer.loopSamples())
                        .append(",atrim=start_sample=").append(layer.loopPhase()).append(":end_sample=")
                        .append(layer.loopPhase() + length).append(",asetpts=PTS-STARTPTS");
            } else if (layer.offsetSamples() > 0) {
                g.append("atrim=start_sample=").append(layer.offsetSamples()).append(":end_sample=")
                        .append(layer.offsetSamples() + length).append(",asetpts=PTS-STARTPTS");
            } else {
                g.append("atrim=end_sample=").append(length);
            }
            g.append(",volume=").append(decibels(layer.gainDb()));
            double seconds = (double) length / RATE;
            if (layer.fadeMs() > 0) {
                double fade = Math.min(layer.fadeMs() / 1000.0, seconds / 3);
                g.append(",afade=t=in:d=").append(num(fade)).append(",afade=t=out:st=")
                        .append(num(Math.max(0, seconds - fade))).append(":d=").append(num(fade));
            } else if (layer.bed()) {
                double fade = Math.min(BED_FADE_MS / 1000.0, seconds / 3);
                g.append(",afade=t=in:d=").append(num(fade)).append(",afade=t=out:st=")
                        .append(num(Math.max(0, seconds - fade))).append(":d=").append(num(fade));
            } else {
                double tail = Math.min(0.03, seconds / 4);
                g.append(",afade=t=out:st=").append(num(Math.max(0, seconds - tail))).append(":d=").append(num(tail));
            }
            g.append(",adelay=delays=").append(layer.startSample()).append("S:all=1,apad=whole_len=")
                    .append(totalSamples).append(",atrim=end_sample=").append(totalSamples).append("[").append(label)
                    .append("];\n");
            (layer.bed() ? bedLabels : fxLabels).add(label);
        }
        List<String> mix = new ArrayList<>();
        mix.add("narr");
        if (beds) {
            for (String label : bedLabels) {
                g.append("[").append(label).append("]");
            }
            g.append(bedLabels.size() == 1 ? "anull" : "amix=inputs=" + bedLabels.size() + ":normalize=0:duration=first");
            String gate = silenceGate(silences);
            if (!gate.isEmpty()) {
                g.append(",volume=eval=frame:volume='").append(gate).append("'");
            }
            g.append("[beds];\n[beds][key]sidechaincompress=threshold=")
                    .append(strongDucking ? "0.02:ratio=10" : "0.03:ratio=6")
                    .append(":attack=15:release=350:makeup=1[ducked];\n");
            mix.add("ducked");
        }
        mix.addAll(fxLabels);
        if (mix.size() == 1) {
            g.append("[narr]alimiter=limit=0.89:level=false:attack=5:release=50[aout]\n");
        } else {
            for (String label : mix) {
                g.append("[").append(label).append("]");
            }
            g.append("amix=inputs=").append(mix.size()).append(":normalize=0:duration=first,atrim=end_sample=")
                    .append(totalSamples).append(",alimiter=limit=0.89:level=false:attack=5:release=50[aout]\n");
        }
        return g.toString();
    }

    /** Product of per-window gain envelopes: 1 outside, ramping to 0 inside each intentional silence. */
    static String silenceGate(List<Silence> silences) {
        if (silences.isEmpty()) {
            return "";
        }
        StringBuilder expr = new StringBuilder();
        double ramp = SILENCE_RAMP_MS / 1000.0;
        for (Silence s : silences) {
            double a = (double) s.startSample() / RATE;
            double b = (double) (s.startSample() + s.lengthSamples()) / RATE;
            if (!expr.isEmpty()) {
                expr.append("*");
            }
            expr.append("if(lt(t,").append(num(a - ramp)).append("),1,if(lt(t,").append(num(a)).append("),(")
                    .append(num(a)).append("-t)/").append(num(ramp)).append(",if(lt(t,").append(num(b))
                    .append("),0,if(lt(t,").append(num(b + ramp)).append("),(t-").append(num(b)).append(")/")
                    .append(num(ramp)).append(",1))))");
        }
        return expr.toString();
    }

    private static String decibels(double db) {
        if (db < -60 || db > 0) {
            throw MediaFailure.blocked("MEDIA_MIX_INVALID", "Gain is out of range");
        }
        return num(db) + "dB";
    }

    static String num(double value) {
        return String.format(Locale.ROOT, "%.4f", value);
    }
}
