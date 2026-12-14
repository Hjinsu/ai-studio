package com.aistudio.localworker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Regression: a class path below a non-ASCII folder (for example {@code OneDrive\바탕 화면}) must reach a child JVM started
 * with {@code java @file} unchanged. Written as UTF-8 on Korean Windows (native MS949) the child got a garbled path.
 */
class JavaArgumentFileTest {
    @TempDir
    Path temp;

    /** Prints the class path it was started with. */
    public static final class ClassPathProbe {
        public static void main(String[] args) {
            System.out.print(System.getProperty("java.class.path"));
        }
    }

    @Test
    void aClassPathBelowAKoreanFolderReachesTheChildUnchanged() throws Exception {
        Path korean = Files.createDirectories(temp.resolve("바탕 화면").resolve("classes"));
        Assumptions.assumeTrue(JavaArgumentFile.charset().newEncoder().canEncode(korean.toString()),
                "the native encoding of this machine cannot represent Hangul at all");
        String classPath = System.getProperty("java.class.path") + java.io.File.pathSeparator + korean;
        Path argfile = temp.resolve("cp.args");
        JavaArgumentFile.writeClassPath(argfile, classPath);

        String java = ProcessHandle.current().info().command().orElseThrow();
        Process child = new ProcessBuilder(java, "@" + argfile, ClassPathProbe.class.getName())
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] out = child.getInputStream().readAllBytes();
        assertThat(child.waitFor(60, TimeUnit.SECONDS)).isTrue();
        assertThat(child.exitValue()).isZero();
        // the child prints in its stdout encoding; compare the folder name decoded the same way
        String printed = new String(out, JavaArgumentFile.charset());
        assertThat(printed).endsWith(korean.toString());
    }

    @Test
    void aPathTheNativeEncodingCannotRepresentIsRefusedNotGarbled() {
        Path argfile = temp.resolve("ascii.args");
        assertThatThrownBy(() -> JavaArgumentFile.writeClassPath(argfile, "C:\\바탕 화면\\app.jar",
                StandardCharsets.US_ASCII)).isInstanceOf(IOException.class).hasMessageContaining("US-ASCII");
        assertThat(argfile).doesNotExist();
    }

    @Test
    void quotesAndBackslashesAreEscapedForTheLauncher() throws Exception {
        Path argfile = temp.resolve("plain.args");
        JavaArgumentFile.writeClassPath(argfile, "C:\\a b\\x\"y.jar", StandardCharsets.UTF_8);
        assertThat(Files.readString(argfile, StandardCharsets.UTF_8)).isEqualTo("-cp \"C:\\\\a b\\\\x\\\"y.jar\"\n");
    }
}
