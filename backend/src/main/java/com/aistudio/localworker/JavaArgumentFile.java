package com.aistudio.localworker;

import java.io.IOException;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * A Java launcher argument file ({@code java @file}) holding a class path. The launcher reads such a file in the
 * platform's native encoding (for example MS949 on Korean Windows), not in UTF-8: a class path below a non-ASCII folder
 * written as UTF-8 reaches the child garbled and its main class is not found. A path the native encoding cannot
 * represent is refused here instead of being written wrongly.
 */
public final class JavaArgumentFile {
    private JavaArgumentFile() {}

    /** The encoding the launcher of this platform reads argument files in. */
    public static Charset charset() {
        String name = System.getProperty("native.encoding");
        return name == null || name.isBlank() ? Charset.defaultCharset() : Charset.forName(name);
    }

    public static void writeClassPath(Path file, String classPath) throws IOException {
        writeClassPath(file, classPath, charset());
    }

    static void writeClassPath(Path file, String classPath, Charset charset) throws IOException {
        String quoted = classPath.replace("\\", "\\\\").replace("\"", "\\\"");
        var encoder = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        java.nio.ByteBuffer bytes;
        try {
            bytes = encoder.encode(CharBuffer.wrap("-cp \"" + quoted + "\"\n"));
        } catch (CharacterCodingException e) {
            throw new IOException("The class path cannot be represented in the native encoding " + charset.name()
                    + "; install the application under a path that encoding can represent", e);
        }
        Files.write(file, Arrays.copyOfRange(bytes.array(), bytes.arrayOffset() + bytes.position(),
                bytes.arrayOffset() + bytes.limit()));
    }
}
