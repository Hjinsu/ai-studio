package com.aistudio.production.localworker;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import com.aistudio.localworker.CliRunner;
import com.aistudio.localworker.LocalWorkerMain;

/**
 * Starts the local Worker as a child of the backend (V2-05C design 4-2, 4-8): the one-time secret goes only to the
 * child's standard input, which stays open while the backend runs; the child gets a new environment from the same
 * allow-list as a CLI child, so no DB, provider or account variable reaches it. A Worker that ends is started again
 * with a new secret; the earlier instance is refused at once.
 */
public class LocalWorkerLauncher implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(LocalWorkerLauncher.class);
    static final String BOOT_LAUNCHER = "org.springframework.boot.loader.launch.PropertiesLauncher";

    private final LocalWorkerHub hub;
    private final LocalWorkerServer server;
    private final Path exchangeRoot;
    private final List<String> workerOptions;
    private final SecureRandom random = new SecureRandom();
    private final ScheduledExecutorService ticks = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "local-worker-launcher");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean running;
    private Process worker;
    private final java.util.function.BooleanSupplier allowed;
    private boolean recovered;
    private OutputStream pipe;
    private int restarts;

    LocalWorkerLauncher(LocalWorkerHub hub, LocalWorkerServer server, Path exchangeRoot, List<String> workerOptions, java.util.function.BooleanSupplier allowed) {
        this.hub = hub;
        this.server = server;
        this.exchangeRoot = exchangeRoot;
        this.workerOptions = List.copyOf(workerOptions);
        this.allowed = allowed;
    }

    @Override
    public synchronized void start() {
        try {
            server.start();
            running = true;
            if (allowed.getAsBoolean()) {
                startWorker();
            }
            ticks.scheduleWithFixedDelay(this::watch, 5, 5, TimeUnit.SECONDS);
            log.info("Local Worker listening on 127.0.0.1:{}", server.port());
        } catch (IOException e) {
            throw new IllegalStateException("The local Worker cannot start", e);
        }
    }

    private void startWorker() throws IOException {
        if (!recovered) {
            hub.recoverOnStart();
            recovered = true;
        }
        launch(server.port());
    }

    private void launch(int port) throws IOException {
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        server.expect(secret);
        Path argfile = classPathFile();
        List<String> command = new ArrayList<>(java(LocalWorkerMain.class.getName(), argfile));
        command.addAll(List.of("--port", Integer.toString(port), "--exchange-root", exchangeRoot.toString(),
                "--java", javaPath(), "--classpath-file", argfile.toString(), "--launcher", bootJar() ? "boot" : "plain"));
        command.addAll(workerOptions);
        var builder = new ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT);
        Map<String, String> environment = builder.environment();
        Map<String, String> parent = System.getenv();
        environment.clear();
        for (String name : CliRunner.ALLOWED_ENVIRONMENT) {
            if (parent.containsKey(name)) {
                environment.put(name, parent.get(name));
            }
        }
        worker = builder.start();
        pipe = worker.getOutputStream();
        pipe.write((Base64.getEncoder().encodeToString(secret) + "\n").getBytes(StandardCharsets.US_ASCII));
        pipe.flush();
        java.util.Arrays.fill(secret, (byte) 0);
        log.info("Local Worker process {} started", worker.pid());
    }

    private synchronized void watch() {
        try {
            hub.expireQuiet();
            if (!running) {
                return;
            }
            if (!allowed.getAsBoolean()) {
                if (worker != null && worker.isAlive() && pipe != null) {
                    pipe.close();
                }
                return;
            }
            if (worker == null) {
                startWorker();
                return;
            }
            if (!worker.isAlive()) {
                if (++restarts > 20) {
                    log.error("Local Worker ended {} times; it is not started again until the backend restarts",
                            restarts);
                    running = false;
                    return;
                }
                log.warn("Local Worker process ended with {}; starting a new instance", worker.exitValue());
                startWorker();
            }
        } catch (RuntimeException | IOException e) {
            log.warn("Local Worker supervision failed", e);
        }
    }

    @Override
    public synchronized void stop() {
        running = false;
        ticks.shutdownNow();
        try {
            if (pipe != null) {
                pipe.close(); // the Worker stops its children and exits
            }
            if (worker != null && !worker.waitFor(10, TimeUnit.SECONDS)) {
                worker.descendants().forEach(ProcessHandle::destroyForcibly);
                worker.destroyForcibly();
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
        hub.closeAll();
        server.close();
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** After the web server and the executor are up; stopped before them. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    static List<String> java(String mainClass, Path argfile) {
        return bootJar() ? List.of(javaPath(), "-Dloader.main=" + mainClass, "@" + argfile, BOOT_LAUNCHER)
                : List.of(javaPath(), "@" + argfile, mainClass);
    }

    private Path argfile;

    /** The class path as a Java argument file: a long class path would exceed the Windows command line limit. */
    private synchronized Path classPathFile() throws IOException {
        if (argfile == null) {
            argfile = java.nio.file.Files.createTempFile("ai-studio-local-worker-", ".args");
            argfile.toFile().deleteOnExit();
            com.aistudio.localworker.JavaArgumentFile.writeClassPath(argfile, classPath());
        }
        return argfile;
    }

    static String javaPath() {
        return ProcessHandle.current().info().command().orElseGet(() -> Path.of(System.getProperty("java.home"), "bin",
                "java").toString());
    }

    static String classPath() {
        return System.getProperty("java.class.path");
    }

    /** {@code java -jar backend.jar}: one jar whose manifest names the Spring Boot start class. */
    static boolean bootJar() {
        String cp = classPath();
        if (cp.contains(java.io.File.pathSeparator) || !cp.endsWith(".jar")) {
            return false;
        }
        try (JarFile jar = new JarFile(cp)) {
            return jar.getManifest() != null && jar.getManifest().getMainAttributes().getValue("Start-Class") != null;
        } catch (IOException e) {
            return false;
        }
    }
}
