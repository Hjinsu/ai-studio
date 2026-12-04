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

/**
 * The local Worker (V2-05C), OFF by default. Only {@code mode=FAKE} runs: the CLI children are the bundled fake, so
 * no subscription CLI, account or paid call can run. {@code mode=REAL} judges every precondition of a real run
 * ({@link RealCliGate}) and refuses to start; this build has no real CLI executor. A request is carried only if it was created with FAKE suppliers
 * while this was on (its grant is FAKE); real and fake work never mix. Not started inside admin, worker or rollback
 * command runs.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "ai-studio.local-worker.enabled", havingValue = "true")
class LocalWorkerConfiguration {
    @Bean
    LocalWorkerGrants localWorkerGrants(LocalWorkerMapper mapper,
            org.springframework.jdbc.core.JdbcTemplate jdbc, Environment environment, OperatingWorkerApproval approval,
            @Value("${ai-studio.local-worker.mode:}") String mode,
            @Value("${ai-studio.local-worker.failure-retries:0}") int failureRetries) {
        if ("REAL".equals(mode)) {
            // design 2-1, 3-5: every precondition is judged; this build has no real executor, so this never passes
            var report = RealCliGate.evaluate(RealCliFacts.read(jdbc, environment, approval.status().startConfirmed()));
            throw new IllegalStateException("Real subscription CLI runs are not allowed: " + report.unmet());
        }
        if (!"FAKE".equals(mode)) {
            throw new IllegalStateException("ai-studio.local-worker.mode must be FAKE or REAL");
        }
        return new LocalWorkerGrants(mapper, failureRetries);
    }

    @Bean
    LocalWorkerHub localWorkerHub(LocalWorkerMapper mapper, ProductionExecutor executor, WorkerPorts.Files files,
            ManualWorkerExchange exchanges, WorkerStageAdoption adoption, DiscoveryExecutionPort discovery,
            PlanningExecutionPort planning, JsonMapper json, com.aistudio.production.edit.EditTasks edits,
            com.aistudio.shared.db.LockRetryingTransactions transactions, com.aistudio.shared.db.BudgetControlLock control,
            @Value("${ai-studio.production.worker.exchange-root}") String exchangeRoot,
            @Value("${ai-studio.local-worker.quiet:PT45S}") Duration quiet) {
        var flow = new UserWorkerFlow(executor, files, exchanges, adoption, executor::selectWorker, discovery, planning,
                json, Instant::now, duration -> Thread.sleep(duration.toMillis()));
        return new LocalWorkerHub(mapper, executor, files, flow, executor::selectWorker, edits,
                Path.of(exchangeRoot).toAbsolutePath().normalize(), json, quiet, Clock.systemUTC(), transactions, control);
    }

    @Bean
    LocalWorkerServer localWorkerServer(LocalWorkerHub hub, JsonMapper json) {
        return new LocalWorkerServer(hub, json, System::currentTimeMillis);
    }

    @Bean
    LocalWorkerLauncher localWorkerLauncher(LocalWorkerHub hub, LocalWorkerServer server, Environment environment,
            @Value("${ai-studio.production.worker.exchange-root}") String exchangeRoot,
            @Value("${ai-studio.local-worker.poll:PT5S}") Duration poll,
            @Value("${ai-studio.local-worker.cli-timeout:PT2M}") Duration cliTimeout,
            @Value("${ai-studio.local-worker.fake-verdict:PASS}") String verdict,
            @Value("${ai-studio.local-worker.fake-fault:none}") String fault) {
        for (String command : List.of("ai-studio.cli.admin", "ai-studio.cli.worker", "ai-studio.cli.rollback")) {
            if (environment.getProperty(command, Boolean.class, false)) {
                throw new IllegalStateException("The local Worker does not run inside a command run");
            }
        }
        if (!verdict.matches("PASS|REVISE|UNCERTAIN") || !fault.matches("none|exit|hang|garbage|large")) {
            throw new IllegalArgumentException("Invalid fake Worker option");
        }
        List<String> options = new ArrayList<>(List.of("--poll-ms", Long.toString(poll.toMillis()), "--cli-timeout-ms",
                Long.toString(cliTimeout.toMillis()), "--fake-verdict", verdict, "--fake-fault", fault));
        return new LocalWorkerLauncher(hub, server, Path.of(exchangeRoot).toAbsolutePath().normalize(), options);
    }
}
