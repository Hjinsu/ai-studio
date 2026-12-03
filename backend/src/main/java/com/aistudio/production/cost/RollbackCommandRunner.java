package com.aistudio.production.cost;

import java.io.PrintStream;
import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.aistudio.shared.api.ApiException;

/**
 * {@code java -jar backend.jar rollback status | rollback block --id <id> --max-request <id> | rollback release --id <id>}.
 * Run only after every new-version process is stopped (V2-05B §25-5). Exit 0 done, 2 refused, 1 error.
 */
@Component
@ConditionalOnProperty(name = "ai-studio.cli.rollback", havingValue = "true")
public class RollbackCommandRunner implements ApplicationRunner, ExitCodeGenerator {
    private final ProductionRollback rollback;
    private final PrintStream out = System.out;
    private int exitCode = 1;

    public RollbackCommandRunner(ProductionRollback rollback) {
        this.rollback = rollback;
    }

    @Override
    public void run(ApplicationArguments args) {
        exitCode = execute(List.of(args.getSourceArgs()));
    }

    int execute(List<String> args) {
        try {
            String command = args.size() < 2 ? "" : args.get(1);
            switch (command) {
                case "status" -> out.println(rollback.state());
                case "block" -> out.println(rollback.block(option(args, "--id"),
                        Long.parseLong(option(args, "--max-request"))));
                case "release" -> out.println(rollback.release(option(args, "--id")));
                default -> {
                    out.println("usage: rollback status | rollback block --id <id> --max-request <id> | "
                            + "rollback release --id <id>");
                    return 2;
                }
            }
            return 0;
        } catch (ApiException | IllegalArgumentException e) {
            out.println("refused: " + e.getMessage());
            return 2;
        }
    }

    private static String option(List<String> args, String name) {
        int at = args.indexOf(name);
        if (at < 0 || at + 1 >= args.size()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return args.get(at + 1);
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
