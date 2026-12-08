package com.aistudio.localworker;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

/**
 * A pinned AI CLI must be the program that actually runs. A batch or PowerShell launcher (claude.cmd and the like)
 * is refused: Windows would run it through cmd.exe or PowerShell, which then starts a program whose bytes the pin
 * never covered. Re-pin the real executable (for Claude Code, its claude.exe) and register it again.
 */
public final class CliExecutables {
    private static final Set<String> SCRIPT_LAUNCHERS = Set.of(".cmd", ".bat", ".ps1");

    private CliExecutables() {}

    public static boolean scriptLauncher(String path) {
        try {
            return scriptLauncher(Path.of(path));
        } catch (java.nio.file.InvalidPathException e) {
            return true;
        }
    }

    public static boolean scriptLauncher(Path file) {
        if (file == null || file.getFileName() == null) {
            return true;
        }
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT).strip();
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1); // Windows ignores trailing dots and spaces
        }
        int dot = name.lastIndexOf('.');
        return dot >= 0 && SCRIPT_LAUNCHERS.contains(name.substring(dot));
    }
}
