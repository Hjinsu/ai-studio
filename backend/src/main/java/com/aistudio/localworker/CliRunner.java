package com.aistudio.localworker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * Runs one CLI child for one job (V2-05C design 4-5, 4-6): a fixed argument array without a shell, a new environment
 * built from an allow-list only (no account, API key, DB or provider variable reaches the child), the job on standard
 * input, bounded standard output, a time limit and termination of the whole process tree.
 */
public final class CliRunner {
    public enum Exit { OK, FAILED, TIMEOUT, START_FAILED, OUTPUT_LIMIT, CANCELLED }

    public record Result(Exit exit, String output, long pid) {}

    /** Only these variables of the Worker's environment are copied into a child; everything else is dropped. */
    public static final List<String> ALLOWED_ENVIRONMENT = List.of("SystemRoot", "SYSTEMROOT", "windir", "TEMP", "TMP",
            "LANG");
    public static final int MAX_OUTPUT = 1024 * 1024;

    private final long timeoutMillis;

    public CliRunner(long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    public Result run(List<String> command, byte[] input, BooleanSupplier cancelled) throws InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        Map<String, String> environment = builder.environment();
        Map<String, String> parent = System.getenv();
        environment.clear();
        for (String name : ALLOWED_ENVIRONMENT) {
            if (parent.containsKey(name)) {
                environment.put(name, parent.get(name));
            }
        }
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            return new Result(Exit.START_FAILED, null, -1);
        }
        long pid = process.pid();
        CompletableFuture<byte[]> output = CompletableFuture.supplyAsync(() -> readBounded(process.getInputStream()));
        try (OutputStream stdin = process.getOutputStream()) {
            stdin.write(input);
        } catch (IOException ignored) {
            // the child ended early; its exit status decides
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
            if (cancelled.getAsBoolean()) {
                kill(process);
                return new Result(Exit.CANCELLED, null, pid);
            }
            if (System.nanoTime() > deadline) {
                kill(process);
                return new Result(Exit.TIMEOUT, null, pid);
            }
        }
        kill(process); // no grandchild outlives its job
        byte[] bytes = output.join();
        if (bytes == null) {
            return new Result(Exit.OUTPUT_LIMIT, null, pid);
        }
        return process.exitValue() == 0
                ? new Result(Exit.OK, new String(bytes, java.nio.charset.StandardCharsets.UTF_8), pid)
                : new Result(Exit.FAILED, null, pid);
    }

    /** Null when the child wrote more than the limit. */
    private static byte[] readBounded(InputStream in) {
        var out = new ByteArrayOutputStream();
        byte[] buffer = new byte[64 * 1024];
        try (in) {
            for (int n; (n = in.read(buffer)) != -1;) {
                if (out.size() + n > MAX_OUTPUT) {
                    return null;
                }
                out.write(buffer, 0, n);
            }
        } catch (IOException e) {
            return new byte[0];
        }
        return out.toByteArray();
    }

    static void kill(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
