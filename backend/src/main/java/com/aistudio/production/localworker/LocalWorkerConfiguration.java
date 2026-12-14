package com.aistudio.production.localworker;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.aistudio.production.contract.DiscoveryExecutionPort;
import com.aistudio.production.contract.PlanningExecutionPort;
import com.aistudio.production.execution.ManualWorkerExchange;
import com.aistudio.production.execution.ProductionExecutor;
import com.aistudio.production.execution.WorkerStageAdoption;
import com.aistudio.production.worker.UserWorkerFlow;
import com.aistudio.production.worker.WorkerPorts;

import tools.jackson.databind.json.JsonMapper;

/** Local Worker supervision is inactive by default; REAL launch waits for the independent durable gates. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "ai-studio.local-worker.enabled", havingValue = "true")
class LocalWorkerConfiguration {
    @Bean
    LocalWorkerGrants localWorkerGrants(LocalWorkerMapper mapper,
            RealWorkerApprovals approvals,
            @Value("${ai-studio.local-worker.mode:}") String mode,
            @Value("${ai-studio.local-worker.failure-retries:0}") int failureRetries) {
        if (!"FAKE".equals(mode) && !"REAL".equals(mode)) {
            throw new IllegalStateException("ai-studio.local-worker.mode must be FAKE or REAL");
        }
        return new LocalWorkerGrants(mapper, failureRetries, mode, approvals);
    }

    @Bean
    LocalWorkerHub localWorkerHub(LocalWorkerMapper mapper, ProductionExecutor executor, WorkerPorts.Files files,
            ManualWorkerExchange exchanges, WorkerStageAdoption adoption, DiscoveryExecutionPort discovery, VisionTasks vision,
            PlanningExecutionPort planning, JsonMapper json, com.aistudio.production.edit.EditTasks edits,
            com.aistudio.shared.db.LockRetryingTransactions transactions, com.aistudio.shared.db.BudgetControlLock control,
            @Value("${ai-studio.production.worker.exchange-root}") String exchangeRoot,
            @Value("${ai-studio.local-worker.quiet:PT45S}") Duration quiet,
            @Value("${ai-studio.local-worker.mode:}") String mode, RealWorkerApprovals approvals, AiEngines engines,
            com.aistudio.production.research.ResearchEvidence evidence,
            org.springframework.beans.factory.ObjectProvider<com.aistudio.production.research.EvidenceCollector> collector) {
        var flow = new UserWorkerFlow(executor, files, exchanges, adoption, executor::selectWorker, discovery, planning,
                json, Instant::now, duration -> Thread.sleep(duration.toMillis()));
        return new LocalWorkerHub(mapper, executor, files, flow, executor::selectWorker, edits,
                Path.of(exchangeRoot).toAbsolutePath().normalize(), json, quiet, Clock.systemUTC(), transactions, control, mode, approvals)
                .withVision(vision).withEngines(engines).withEvidence(evidence, collector.getIfAvailable());
    }

    @Bean
    LocalWorkerServer localWorkerServer(LocalWorkerHub hub, JsonMapper json,
            @Value("${ai-studio.local-worker.mode:}") String mode) {
        return new LocalWorkerServer(hub, json, System::currentTimeMillis, mode);
    }

    @Bean
    LocalWorkerLauncher localWorkerLauncher(LocalWorkerHub hub, LocalWorkerServer server, Environment environment,
            @Value("${ai-studio.production.worker.exchange-root}") String exchangeRoot,
            @Value("${ai-studio.local-worker.poll:PT5S}") Duration poll,
            @Value("${ai-studio.local-worker.cli-timeout:PT2M}") Duration cliTimeout,
            @Value("${ai-studio.local-worker.fake-verdict:PASS}") String verdict,
            @Value("${ai-studio.local-worker.fake-fault:none}") String fault,
            @Value("${ai-studio.local-worker.fake-edit-verdict:PASS}") String editVerdict,
            @Value("${ai-studio.local-worker.mode:}") String mode, RealWorkerApprovals approvals) {
        for (String command : List.of("ai-studio.cli.admin", "ai-studio.cli.worker", "ai-studio.cli.rollback")) {
            if (environment.getProperty(command, Boolean.class, false)) {
                throw new IllegalStateException("The local Worker does not run inside a command run");
            }
        }
        if (!verdict.matches("PASS|REVISE|UNCERTAIN") || !fault.matches("none|exit|hang|garbage|large|review-garbage")
                || !editVerdict.matches("PASS|REVISE|BLOCK")) {
            throw new IllegalArgumentException("Invalid fake Worker option");
        }
        List<String> options = new ArrayList<>(List.of("--poll-ms", Long.toString(poll.toMillis()), "--cli-timeout-ms",
                Long.toString(cliTimeout.toMillis()), "--fake-verdict", verdict, "--fake-fault", fault,
                "--fake-edit-verdict", editVerdict));
        if ("REAL".equals(mode)) {
            options.addAll(List.of("--role-mode", "REAL"));
            if (environment.getProperty("ai-studio.local-worker.cli.structured-output", Boolean.class, false)) {
                options.addAll(List.of("--structured-output", "true"));
            }
            for (String name : List.of("claude", "codex", "codex-node")) {
                for (String property : List.of(name + "-path", name + "-sha256")) {
                    options.addAll(List.of("--" + property,
                            environment.getProperty("ai-studio.local-worker.cli." + property, "")));
                }
            }
        }
        return new LocalWorkerLauncher(hub, server, Path.of(exchangeRoot).toAbsolutePath().normalize(), options,
                () -> "FAKE".equals(mode) || ("REAL".equals(mode) && approvals.ready()));
    }
}
