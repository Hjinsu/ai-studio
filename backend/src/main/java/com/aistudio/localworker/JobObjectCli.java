package com.aistudio.localworker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.BaseTSD.SIZE_T;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinBase.PROCESS_INFORMATION;
import com.sun.jna.platform.win32.WinBase.SECURITY_ATTRIBUTES;
import com.sun.jna.platform.win32.WinBase.STARTUPINFO;
import com.sun.jna.platform.win32.WinDef.DWORD;
import com.sun.jna.platform.win32.WinNT.HANDLE;
import com.sun.jna.platform.win32.WinNT.IO_COUNTERS;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;

/**
 * A CLI child inside a Windows Job Object (V2-05C design 4-5, 4-6), as the protected FFmpeg runner does: created
 * suspended and already in its Job (no window in which a grandchild escapes), a new environment block from the
 * allow-list only, standard input and output as files of its own work folder, a memory limit, and kill-on-close.
 * The end is confirmed only when the Job holds no process any more; otherwise the result is {@code UNCONFIRMED} and the
 * caller must not run the job again on its own.
 */
final class JobObjectCli {
    private static final int JOB_LIST = 0x0002000d;
    private static final int HANDLE_LIST = 0x00020002;
    /** NO_WINDOW | EXTENDED_STARTUPINFO_PRESENT | SUSPENDED | UNICODE_ENVIRONMENT */
    private static final int CREATE_FLAGS = 0x08080004 | 0x400;

    public interface JobApi extends StdCallLibrary {
        HANDLE CreateJobObjectW(Pointer attributes, WString name);
        boolean SetInformationJobObject(HANDLE job, int informationClass, Pointer information, int size);
        boolean QueryInformationJobObject(HANDLE job, int informationClass, Pointer information, int size,
                IntByReference returned);
        boolean TerminateJobObject(HANDLE job, int exitCode);
        boolean IsProcessInJob(HANDLE process, HANDLE job, IntByReference member);
        boolean InitializeProcThreadAttributeList(Pointer list, int count, int flags, Pointer size);
        boolean UpdateProcThreadAttribute(Pointer list, int flags, SIZE_T key, Pointer value, SIZE_T bytes,
                Pointer previous, Pointer returned);
        void DeleteProcThreadAttributeList(Pointer list);
        boolean CreateProcessW(WString executable, char[] commandLine, Pointer processAttributes,
                Pointer threadAttributes, boolean inherit, int flags, Pointer environment, WString directory,
                StartupEx startup, PROCESS_INFORMATION process);
        int ResumeThread(HANDLE thread);
    }

    @Structure.FieldOrder({"startup", "attributes"})
    public static class StartupEx extends Structure {
        public STARTUPINFO startup = new STARTUPINFO();
        public Pointer attributes;
    }

    @Structure.FieldOrder({"processTime", "jobTime", "flags", "minimumWorkingSet", "maximumWorkingSet",
            "activeProcessLimit", "affinity", "priority", "scheduling"})
    public static class BasicLimits extends Structure {
        public long processTime;
        public long jobTime;
        public int flags;
        public SIZE_T minimumWorkingSet = new SIZE_T();
        public SIZE_T maximumWorkingSet = new SIZE_T();
        public int activeProcessLimit;
        public SIZE_T affinity = new SIZE_T();
        public int priority;
        public int scheduling;
    }

    @Structure.FieldOrder({"basic", "io", "processMemory", "jobMemory", "peakProcess", "peakJob"})
    public static class Limits extends Structure {
        public BasicLimits basic = new BasicLimits();
        public IO_COUNTERS io = new IO_COUNTERS();
        public SIZE_T processMemory = new SIZE_T();
        public SIZE_T jobMemory = new SIZE_T();
        public SIZE_T peakProcess = new SIZE_T();
        public SIZE_T peakJob = new SIZE_T();
    }

    private final Kernel32 kernel = Kernel32.INSTANCE;
    private final JobApi api = Native.load("kernel32", JobApi.class);

    CliRunner.Result run(List<String> command, Map<String, String> environment, byte[] input, Path work,
            Duration timeout, BooleanSupplier cancelled) throws IOException {
        Path in = work.resolve("stdin.bin");
        Path out = work.resolve("stdout.bin");
        Files.write(in, input);
        HANDLE job = api.CreateJobObjectW(null, null);
        require(valid(job), "CreateJobObjectW");
        PROCESS_INFORMATION process = new PROCESS_INFORMATION();
        SECURITY_ATTRIBUTES inheritable = new SECURITY_ATTRIBUTES();
        inheritable.bInheritHandle = true;
        HANDLE stdin = null;
        HANDLE stdout = null;
        HANDLE stderr = null;
        boolean created = false;
        try {
            var limits = new Limits();
            limits.basic.flags = 0x2200; // KILL_ON_JOB_CLOSE | JOB_MEMORY
            limits.jobMemory = new SIZE_T(2L * 1024 * 1024 * 1024);
            limits.write();
            require(api.SetInformationJobObject(job, 9, limits.getPointer(), limits.size()), "SetInformationJobObject");
            stdin = kernel.CreateFile(in.toString(), 0x80000000, 1, inheritable, 3, 0x80, null);
            stdout = kernel.CreateFile(out.toString(), 0x40000000, 1, inheritable, 2, 0x80, null);
            stderr = kernel.CreateFile("NUL", 0x40000000, 3, inheritable, 3, 0x80, null);
            require(valid(stdin) && valid(stdout) && valid(stderr), "Open CLI standard files");
            var startup = new StartupEx();
            startup.startup.cb = new DWORD(startup.size());
            startup.startup.dwFlags = WinBase.STARTF_USESTDHANDLES;
            startup.startup.hStdInput = stdin;
            startup.startup.hStdOutput = stdout;
            startup.startup.hStdError = stderr;
            try (var size = new Memory(Native.SIZE_T_SIZE); var env = environment(environment)) {
                size.clear();
                api.InitializeProcThreadAttributeList(null, 2, 0, size);
                long bytes = Native.SIZE_T_SIZE == 8 ? size.getLong(0) : Integer.toUnsignedLong(size.getInt(0));
                require(bytes > 0 && bytes < 65536, "InitializeProcThreadAttributeList size");
                try (var attrs = new Memory(bytes); var jobs = handles(job); var stdio = handles(stdin, stdout, stderr)) {
                    require(api.InitializeProcThreadAttributeList(attrs, 2, 0, size), "InitializeProcThreadAttributeList");
                    try {
                        attribute(attrs, JOB_LIST, jobs);
                        attribute(attrs, HANDLE_LIST, stdio);
                        startup.attributes = attrs;
                        if (cancelled.getAsBoolean()) {
                            return new CliRunner.Result(CliRunner.Exit.CANCELLED, null, -1);
                        }
                        if (!api.CreateProcessW(new WString(command.getFirst()), commandLine(command), null, null, true,
                                CREATE_FLAGS, env, new WString(work.toString()), startup, process)) {
                            return new CliRunner.Result(CliRunner.Exit.START_FAILED, null, -1);
                        }
                        created = true;
                    } finally {
                        api.DeleteProcThreadAttributeList(attrs);
                    }
                }
            }
            var member = new IntByReference();
            require(api.IsProcessInJob(process.hProcess, job, member) && member.getValue() != 0, "IsProcessInJob");
            long pid = kernel.GetProcessId(process.hProcess);
            if (cancelled.getAsBoolean()) {
                return new CliRunner.Result(CliRunner.Exit.CANCELLED, null, -1);
            }
            require(api.ResumeThread(process.hThread) == 1, "ResumeThread");
            close(stdout);
            stdout = null;
            CliRunner.Exit stop = null;
            long end = System.nanoTime() + timeout.toNanos();
            while (kernel.WaitForSingleObject(process.hProcess, 200) != 0) {
                if (cancelled.getAsBoolean()) {
                    stop = CliRunner.Exit.CANCELLED;
                } else if (System.nanoTime() > end) {
                    stop = CliRunner.Exit.TIMEOUT;
                } else if (Files.size(out) > CliRunner.MAX_OUTPUT) {
                    stop = CliRunner.Exit.OUTPUT_LIMIT;
                }
                if (stop != null) {
                    break;
                }
            }
            if (!ended(job)) {
                return new CliRunner.Result(CliRunner.Exit.UNCONFIRMED, null, pid);
            }
            if (stop != null) {
                return new CliRunner.Result(stop, null, pid);
            }
            if (Files.size(out) > CliRunner.MAX_OUTPUT) {
                return new CliRunner.Result(CliRunner.Exit.OUTPUT_LIMIT, null, pid);
            }
            var code = new IntByReference();
            require(kernel.GetExitCodeProcess(process.hProcess, code), "GetExitCodeProcess");
            if (code.getValue() != 0) {
                CliDiagnostics.exit(code.getValue(), Files.readString(out, StandardCharsets.UTF_8));
                return new CliRunner.Result(CliRunner.Exit.FAILED, null, pid);
            }
            return new CliRunner.Result(CliRunner.Exit.OK, Files.readString(out, StandardCharsets.UTF_8), pid);
        } finally {
            if (created && active(job) != 0) {
                api.TerminateJobObject(job, 1);
            }
            close(process.hThread);
            close(process.hProcess);
            close(stdin);
            close(stdout);
            close(stderr);
            close(job); // KILL_ON_JOB_CLOSE: nothing of this job outlives it
        }
    }

    /** Stops the whole Job and confirms it is empty; false when processes remain after five seconds. */
    private boolean ended(HANDLE job) throws IOException {
        if (active(job) != 0) {
            api.TerminateJobObject(job, 1);
        }
        long end = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (active(job) != 0 && System.nanoTime() < end) {
            java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L);
        }
        return active(job) == 0;
    }

    private int active(HANDLE job) throws IOException {
        try (var info = new Memory(48)) {
            require(api.QueryInformationJobObject(job, 1, info, (int) info.size(), null), "QueryInformationJobObject");
            return info.getInt(40); // JOBOBJECT_BASIC_ACCOUNTING_INFORMATION.ActiveProcesses
        }
    }

    /** {@code NAME=value\0...\0\0} in UTF-16; nothing outside the given map. */
    static Memory environment(Map<String, String> values) {
        StringBuilder block = new StringBuilder();
        values.entrySet().stream().sorted(Map.Entry.comparingByKey(String.CASE_INSENSITIVE_ORDER)).forEach(e -> {
            if (e.getKey().indexOf('=') >= 0 || e.getKey().indexOf('\0') >= 0 || e.getValue().indexOf('\0') >= 0) {
                throw new IllegalArgumentException("Invalid environment entry");
            }
            block.append(e.getKey()).append('=').append(e.getValue()).append('\0');
        });
        block.append('\0');
        if (values.isEmpty()) {
            block.append('\0');
        }
        byte[] bytes = block.toString().getBytes(StandardCharsets.UTF_16LE);
        var memory = new Memory(bytes.length);
        memory.write(0, bytes, 0, bytes.length);
        return memory;
    }

    private void attribute(Memory list, int key, Memory handles) throws IOException {
        require(api.UpdateProcThreadAttribute(list, 0, new SIZE_T(key), handles, new SIZE_T(handles.size()), null, null),
                "UpdateProcThreadAttribute");
    }

    private static Memory handles(HANDLE... values) {
        var pointer = new Memory((long) values.length * Native.POINTER_SIZE);
        for (int i = 0; i < values.length; i++) {
            pointer.setPointer((long) i * Native.POINTER_SIZE, values[i].getPointer());
        }
        return pointer;
    }

    private static boolean valid(HANDLE handle) {
        return handle != null && handle.getPointer() != null && !WinBase.INVALID_HANDLE_VALUE.equals(handle);
    }

    private void close(HANDLE handle) {
        if (valid(handle)) {
            kernel.CloseHandle(handle);
        }
    }

    private void require(boolean ok, String function) throws IOException {
        if (!ok) {
            throw new IOException(function + " failed (" + kernel.GetLastError() + ")");
        }
    }

    /** Windows command line with the quoting of CommandLineToArgvW; no shell is involved. */
    static char[] commandLine(List<String> command) {
        StringBuilder line = new StringBuilder();
        for (String value : command) {
            if (!line.isEmpty()) {
                line.append(' ');
            }
            if (value.indexOf('\0') >= 0) {
                throw new IllegalArgumentException("NUL in CLI argument");
            }
            line.append('"');
            int slashes = 0;
            for (int i = 0; i < value.length(); i++) {
                char next = value.charAt(i);
                if (next == '\\') {
                    slashes++;
                } else {
                    line.append("\\".repeat(next == '"' ? 2 * slashes + 1 : slashes));
                    line.append(next);
                    slashes = 0;
                }
            }
            line.append("\\".repeat(2 * slashes)).append('"');
        }
        if (line.length() >= 32767) {
            throw new IllegalArgumentException("CLI command line exceeds the Windows limit");
        }
        return (line.toString() + '\0').toCharArray();
    }
}
