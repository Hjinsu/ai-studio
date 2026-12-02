package com.aistudio.production.worker;

import java.io.PrintStream;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.execution.ManualWorkerExchange;
import com.aistudio.production.execution.ProductionExecutor;
import com.aistudio.production.execution.WorkerStageAdoption;

import tools.jackson.databind.json.JsonMapper;

/**
 * User-run Worker command: {@code java -jar backend.jar worker run --request <id> [--wait-minutes 30]}.
 * One invocation handles one step and exits; there is no loop over steps or requests (unattended runs are not
 * approved). Exit 0 adopted/selected, 3 waiting or timed out, 2 refused, 1 error.
 */
@Component
@ConditionalOnProperty(name = "ai-studio.cli.worker", havingValue = "true")
public class WorkerCommandRunner implements ApplicationRunner, ExitCodeGenerator {
    private final ObjectProvider<WorkerPorts.Sessions> sessions;
    private final ObjectProvider<WorkerPorts.Files> files;
    private final ManualWorkerExchange exchanges;
    private final WorkerStageAdoption adoption;
    private final ObjectProvider<ProductionExecutor> executor;
    private final DiscoveryExecutionPort discovery;
    private final PlanningExecutionPort planning;
    private final JsonMapper json;
    private final PrintStream out = System.out;
    private int exitCode = 1;

    public WorkerCommandRunner(ObjectProvider<WorkerPorts.Sessions> sessions, ObjectProvider<WorkerPorts.Files> files,
            ManualWorkerExchange exchanges, WorkerStageAdoption adoption, ObjectProvider<ProductionExecutor> executor,
            DiscoveryExecutionPort discovery, PlanningExecutionPort planning, JsonMapper json) {
        this.sessions = sessions;
        this.files = files;
        this.exchanges = exchanges;
        this.adoption = adoption;
        this.executor = executor;
        this.discovery = discovery;
        this.planning = planning;
        this.json = json;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> raw = List.of(args.getSourceArgs());
        if (raw.size() < 2 || !"worker".equals(raw.get(0)) || !"run".equals(raw.get(1))) {
            out.println("usage: worker run --request <id> [--wait-minutes 30]");
            exitCode = 2;
            return;
        }
        long request;
        long minutes;
        try {
            request = Long.parseLong(option(raw, "request", null));
            minutes = Long.parseLong(option(raw, "wait-minutes", "30"));
        } catch (RuntimeException e) {
            out.println("invalid --request or --wait-minutes");
            exitCode = 2;
            return;
        }
        if (request < 1 || minutes < 1 || minutes > 240) {
            out.println("invalid --request or --wait-minutes");
            exitCode = 2;
            return;
        }
        var s = sessions.getIfAvailable();
        var f = files.getIfAvailable();
        var e = executor.getIfAvailable();
        if (s == null || f == null || e == null) {
            out.println("WORKER_UNAVAILABLE: the user-run Worker exchange is not configured");
            exitCode = 2;
            return;
        }
        var flow = new UserWorkerFlow(s, f, exchanges, adoption, e::selectWorker, discovery, planning, json,
                Instant::now, d -> Thread.sleep(d.toMillis()));
        var outcome = flow.run(request, "user-worker-" + UUID.randomUUID(), Duration.ofMinutes(minutes),
                Duration.ofSeconds(5));
        out.println(outcome.status() + (outcome.stage() == null ? "" : " " + outcome.stage())
                + (outcome.requestFile() == null ? "" : " " + outcome.requestFile())
                + (outcome.detail() == null ? "" : " " + outcome.detail()));
        exitCode = switch (outcome.status()) {
            case ADOPTED, ALREADY_APPLIED, SELECTED -> 0;
            case TIMED_OUT, INSTRUCTIONS_UNAVAILABLE, REVISION_REQUIRED, HELD -> 3;
            case REJECTED, ENDED, LEASE_UNAVAILABLE, NOT_A_WORKER_STAGE -> 2;
            case FILE_ERROR -> 1;
        };
    }

    private static String option(List<String> args, String name, String fallback) {
        String flag = "--" + name;
        String value = null;
        for (int i = 2; i < args.size(); i++) {
            String arg = args.get(i);
            if (arg.equals(flag) || arg.startsWith(flag + "=")) {
                if (value != null) {
                    throw new IllegalArgumentException(name);
                }
                value = arg.equals(flag) ? args.get(++i) : arg.substring(flag.length() + 1);
            }
        }
        return value == null ? fallback : value;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
