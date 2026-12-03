package com.aistudio.localworker;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import com.aistudio.production.contract.ProductionStage;
import com.aistudio.production.script.ScriptVerdict;
import com.aistudio.production.stage.fake.FakeWorkerAuthor;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The FAKE stand-in for {@code claude -p} and {@code codex exec} (V2-05C L0/fake). Reads one job from standard input:
 * {@code {"role":"CLAUDE"|"CODEX","request":<request envelope text>,"draft":<payload or null>}} and writes the payload
 * the role produces to standard output. No model, account, network or file outside the job is used.
 *
 * <p>Arguments: {@code --verdict PASS|REVISE|UNCERTAIN} (Codex SCRIPT verdict), {@code --fault none|exit|hang|garbage|
 * large} for failure tests.
 */
public final class FakeCli {
    private FakeCli() {}

    public static void main(String[] args) throws Exception {
        String verdict = option(args, "--verdict", "PASS");
        String fault = option(args, "--fault", "none");
        switch (fault) {
            case "exit" -> System.exit(7);
            case "hang" -> Thread.sleep(Long.MAX_VALUE);
            case "large" -> {
                System.out.write(new byte[2 * 1024 * 1024]);
                System.out.flush();
                return;
            }
            default -> { }
        }
        var json = JsonMapper.builder().build();
        JsonNode job = json.readTree(new String(System.in.readAllBytes(), StandardCharsets.UTF_8));
        if ("EDIT".equals(job.path("kind").asString(""))) {
            if (!"CLAUDE".equals(job.path("role").asString())) {
                throw new IOException("Only Claude edits");
            }
            String plan = "garbage".equals(fault) ? "{not json"
                    : new com.aistudio.production.stage.fake.FakeEditor(json).plan(job.path("request").asString(),
                            job.path("inputSha256").asString(), job.path("revision").asInt());
            PrintStream stdout = new PrintStream(System.out, true, StandardCharsets.UTF_8);
            stdout.print(plan);
            stdout.flush();
            return;
        }
        JsonNode request = json.readTree(job.path("request").asString());
        ProductionStage stage = ProductionStage.valueOf(request.path("identity").path("stage").asString());
        String input = request.path("input").asString();
        String instructions = request.path("instructions").asString();
        var author = new FakeWorkerAuthor(json);
        String out = switch (job.path("role").asString()) {
            case "CLAUDE" -> author.draft(stage, input, instructions);
            case "CODEX" -> author.review(stage, input, instructions, job.path("draft").asString(),
                    ScriptVerdict.Word.valueOf(verdict));
            default -> throw new IOException("Unknown role");
        };
        if ("garbage".equals(fault)) {
            out = "{not json";
        }
        PrintStream stdout = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        stdout.print(out);
        stdout.flush();
    }

    static String option(String[] args, String name, String fallback) {
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].equals(name)) {
                return args[i + 1];
            }
        }
        return fallback;
    }
}
