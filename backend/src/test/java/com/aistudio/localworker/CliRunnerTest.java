package com.aistudio.localworker;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** V2-05C design 4-5, 4-6: what a CLI child receives and how its end is classified. */
class CliRunnerTest {
    @TempDir
    Path temp;

    /** Prints the names of its environment variables. */
    public static final class EnvironmentProbe {
        public static void main(String[] args) {
            System.out.print(String.join(",", System.getenv().keySet()));
        }
    }

    @Test
    void theChildSeesOnlyTheAllowedEnvironment() throws Exception {
        var result = new CliRunner(60_000).run(java(EnvironmentProbe.class.getName()), new byte[0], () -> false);
        assertThat(result.exit()).isEqualTo(CliRunner.Exit.OK);
        var names = Arrays.stream(result.output().split(",")).filter(name -> !name.isEmpty()).toList();
        assertThat(CliRunner.ALLOWED_ENVIRONMENT).containsAll(names);
        assertThat(names).noneMatch(name -> name.startsWith("ANTHROPIC") || name.startsWith("OPENAI")
                || name.startsWith("CODEX") || name.startsWith("CLAUDE") || name.startsWith("AI_STUDIO")
                || name.equals("PATH") || name.equals("USERPROFILE") || name.equals("APPDATA"));
    }

    /** Prints the image files of its working folder and their sizes. */
    public static final class FolderProbe {
        public static void main(String[] args) throws IOException {
            try (var files = Files.list(Path.of("").toAbsolutePath())) {
                System.out.print(String.join(",", files.map(Path::getFileName).map(Path::toString)
                        .filter(name -> name.startsWith("image-")).sorted().map(name -> {
                            try {
                                return name + ":" + Files.size(Path.of(name));
                            } catch (IOException e) {
                                throw new java.io.UncheckedIOException(e);
                            }
                        }).toList()));
            }
        }
    }

    @Test
    void verifiedFilesAreThePlainImageFilesOfTheChildsOwnWorkingFolder() throws Exception {
        var files = new java.util.LinkedHashMap<String, byte[]>();
        files.put("image-00.png", new byte[] {1, 2, 3});
        files.put("image-01.jpg", new byte[] {4, 5, 6, 7});
        var result = new CliRunner(60_000).run(java(FolderProbe.class.getName()), new byte[0], files, () -> false);
        assertThat(result.exit()).isEqualTo(CliRunner.Exit.OK);
        assertThat(result.output()).isEqualTo("image-00.png:3,image-01.jpg:4");
        // a name that could leave the folder or is not an attachment never starts a child
        for (String name : List.of("../image-00.png", "image-00.png/x", "notes.txt", "image-0.png")) {
            assertThat(new CliRunner(60_000).run(java(FolderProbe.class.getName()), new byte[0],
                    java.util.Map.of(name, new byte[] {1}), () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
        }
    }

    @Test
    void endsAreClassifiedAndTheTreeIsStopped() throws Exception {
        assertThat(new CliRunner(60_000).run(fake("exit"), new byte[0], () -> false).exit())
                .isEqualTo(CliRunner.Exit.FAILED);
        var hung = new CliRunner(1_500).run(fake("hang"), new byte[0], () -> false);
        assertThat(hung.exit()).isEqualTo(CliRunner.Exit.TIMEOUT);
        assertThat(ProcessHandle.of(hung.pid()).map(ProcessHandle::isAlive).orElse(false)).isFalse();
        var stopped = new CliRunner(60_000).run(fake("hang"), new byte[0], () -> true);
        assertThat(stopped.exit()).isEqualTo(CliRunner.Exit.CANCELLED);
        assertThat(new CliRunner(5_000).run(List.of(Path.of(temp.toString(), "missing.exe").toString()), new byte[0],
                () -> false).exit()).isEqualTo(CliRunner.Exit.START_FAILED);
    }

    @Test
    void aChildIgnoringLargeInputStillTimesOutInThePlainRunner() throws Exception {
        var result = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(4),
                () -> new CliRunner(500).plain(fake("hang"), new byte[128 * 1024], () -> false));
        assertThat(result.exit()).isEqualTo(CliRunner.Exit.TIMEOUT);
        assertThat(ProcessHandle.of(result.pid()).map(ProcessHandle::isAlive).orElse(false)).isFalse();
    }

    @Test
    void outputOverTheLimitIsNotUsed() throws Exception {
        var result = new CliRunner(60_000).run(fake("large"), new byte[0], () -> false);
        assertThat(result.exit()).isEqualTo(CliRunner.Exit.OUTPUT_LIMIT);
        assertThat(result.output()).isNull();
    }

    private List<String> fake(String fault) throws IOException {
        List<String> command = new ArrayList<>(java(FakeCli.class.getName()));
        command.addAll(List.of("--fault", fault));
        return command;
    }

    /** The test class path through an argument file, as the launcher does (Windows command line limit). */
    private List<String> java(String main) throws IOException {
        Path argfile = temp.resolve("cp.args");
        if (!Files.exists(argfile)) {
            JavaArgumentFile.writeClassPath(argfile, System.getProperty("java.class.path"));
        }
        String java = ProcessHandle.current().info().command().orElseThrow();
        return List.of(java, "@" + argfile, main);
    }
}
