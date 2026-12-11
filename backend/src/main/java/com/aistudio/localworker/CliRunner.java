package com.aistudio.localworker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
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
    /** {@code UNCONFIRMED}: the child's end could not be proven; nothing may run the job again on its own. */
    /** USAGE_LIMIT: the CLI ended normally with its documented usage-limit message instead of an answer (V28). */
    public enum Exit { OK, FAILED, TIMEOUT, START_FAILED, OUTPUT_LIMIT, CANCELLED, UNCONFIRMED, USAGE_LIMIT }

    public record Result(Exit exit, String output, long pid, String assessment) {
        public Result(Exit exit, String output, long pid) {
            this(exit, output, pid, null);
        }
    }

    /** Only these variables of the Worker's environment are copied into a child; everything else is dropped. */
    public static final List<String> ALLOWED_ENVIRONMENT = List.of("SystemRoot", "SYSTEMROOT", "windir", "TEMP", "TMP",
            "LANG");
    public static final int MAX_OUTPUT = 1024 * 1024;

    private final long timeoutMillis;

    public CliRunner(long timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }

    static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Windows");

    /** The allow-listed variables of this process. */
    static Map<String, String> allowedEnvironment() {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        Map<String, String> parent = System.getenv();
        for (String name : ALLOWED_ENVIRONMENT) {
            if (parent.containsKey(name)) {
                out.put(name, parent.get(name));
            }
        }
        return out;
    }

    static final String OUTPUT_SCHEMA = "output-schema.json";

    /** On Windows the child runs inside a Job Object (design 4-6); elsewhere as a plain process tree. */
    public Result run(List<String> command, byte[] input, BooleanSupplier cancelled) throws InterruptedException {
        return run(command, input, Map.of(), cancelled);
    }

    /**
     * @param files bytes the caller already verified, written into the child's own new, empty working folder before it
     *        starts (Claude Vision attachments); the names are the schema or plain image file names, never paths
     */
    public Result run(List<String> command, byte[] input, Map<String, byte[]> files, BooleanSupplier cancelled)
            throws InterruptedException {
        if (!files.keySet().stream().allMatch(name -> OUTPUT_SCHEMA.equals(name) || name.matches("image-[0-9]{2}\\.(png|jpg)"))) {
            return new Result(Exit.START_FAILED, null, -1);
        }
        if (WINDOWS) {
            java.nio.file.Path work = null;
            try {
                work = java.nio.file.Files.createTempDirectory("ai-studio-cli-");
                place(work, files);
                return new JobObjectCli().run(command, allowedEnvironment(), input, work,
                        java.time.Duration.ofMillis(timeoutMillis), cancelled);
            } catch (IOException | RuntimeException e) {
                return new Result(Exit.START_FAILED, null, -1);
            } finally {
                delete(work);
            }
        }
        return plain(command, input, files, cancelled);
    }

    private static void place(java.nio.file.Path work, Map<String, byte[]> files) throws IOException {
        for (var file : files.entrySet()) {
            java.nio.file.Files.write(work.resolve(file.getKey()), file.getValue(), java.nio.file.StandardOpenOption.CREATE_NEW);
        }
    }

    private static void delete(java.nio.file.Path work) {
        if (work == null) {
            return;
        }
        try (var files = java.nio.file.Files.list(work)) {
            for (var file : files.toList()) {
                java.nio.file.Files.deleteIfExists(file);
            }
            java.nio.file.Files.deleteIfExists(work);
        } catch (IOException ignored) {
            // a leftover temporary folder holds no secret: only the job and its output
        }
    }

    Result plain(List<String> command, byte[] input, BooleanSupplier cancelled) throws InterruptedException {
        return plain(command, input, Map.of(), cancelled);
    }

    Result plain(List<String> command, byte[] input, Map<String, byte[]> files, BooleanSupplier cancelled)
            throws InterruptedException {
        java.nio.file.Path work = null;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        try {
            work = java.nio.file.Files.createTempDirectory("ai-studio-cli-");
            var stdin = java.nio.file.Files.write(work.resolve("stdin"), input);
            place(work, files);
            if (cancelled.getAsBoolean()) {
                return new Result(Exit.CANCELLED, null, -1);
            }
            if (System.nanoTime() >= deadline) {
                return new Result(Exit.TIMEOUT, null, -1);
            }
            return runPlain(command, stdin, files.isEmpty() ? null : work, deadline, cancelled);
        } catch (IOException e) {
            return new Result(Exit.START_FAILED, null, -1);
        } finally {
            delete(work);
        }
    }

    private Result runPlain(List<String> command, java.nio.file.Path stdin, java.nio.file.Path directory, long deadline,
            BooleanSupplier cancelled) throws InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(command).redirectInput(stdin.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        if (directory != null) {
            builder.directory(directory.toFile()); // the child works where its files are, as on Windows
        }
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
        try {
            while (!output.isDone() || process.isAlive()) {
                if (cancelled.getAsBoolean()) {
                    return new Result(kill(process) ? Exit.CANCELLED : Exit.UNCONFIRMED, null, pid);
                }
                if (System.nanoTime() >= deadline) {
                    return new Result(kill(process) ? Exit.TIMEOUT : Exit.UNCONFIRMED, null, pid);
                }
                Thread.sleep(25);
            }
        } catch (InterruptedException e) {
            kill(process);
            throw e;
        }
        byte[] bytes = output.join();
        if (bytes == null) {
            return new Result(Exit.OUTPUT_LIMIT, null, pid);
        }
        String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        if (process.exitValue() != 0) {
            CliDiagnostics.exit(process.exitValue(), text);
            return new Result(Exit.FAILED, null, pid);
        }
        return new Result(Exit.OK, text, pid);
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

    private static boolean kill(Process process) {
        var descendants = process.descendants().toList();
        descendants.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            return process.waitFor(10, TimeUnit.SECONDS) && descendants.stream().noneMatch(ProcessHandle::isAlive);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
