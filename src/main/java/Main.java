import java.io.File;
 import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.Set;

public class Main {
    private static final Set<String> BUILTINS = Set.of("echo", "exit", "type", "pwd", "cd", "jobs");

    /** Holds info about a running background job. */
    record Job(int num, Process process, String command) {}

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        // Track CWD manually since Java can't change the OS-level working directory
        String currentDir = System.getProperty("user.dir");
        int jobCounter = 0;                      // monotonically-increasing job number
        List<Job> bgJobs = new ArrayList<>();   // live background jobs

        while (true) {
            // Auto-reap completed background jobs before each prompt
            reapDoneJobs(bgJobs, System.out);
            System.out.print("$ ");
            String input = scanner.nextLine();
            if (input.trim().isEmpty()) continue;

            List<String> tokens = parseArgs(input);
            if (tokens.isEmpty()) continue;

            // Extract stdout/stderr redirections from token list
            String stdoutFile = null;
            boolean appendStdout = false;
            String stderrFile = null;
            boolean appendStderr = false;
            List<String> cmdTokens = new ArrayList<>();
            for (int i = 0; i < tokens.size(); i++) {
                String t = tokens.get(i);
                if ((t.equals(">") || t.equals("1>")) && i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(++i);
                    appendStdout = false;
                } else if ((t.equals(">>") || t.equals("1>>")) && i + 1 < tokens.size()) {
                    stdoutFile = tokens.get(++i);
                    appendStdout = true;
                } else if (t.equals("2>") && i + 1 < tokens.size()) {
                    stderrFile = tokens.get(++i);
                    appendStderr = false;
                } else if (t.equals("2>>") && i + 1 < tokens.size()) {
                    stderrFile = tokens.get(++i);
                    appendStderr = true;
                } else {
                    cmdTokens.add(t);
                }
            }

            String cmd = cmdTokens.isEmpty() ? "" : cmdTokens.get(0);
            List<String> cmdArgs = cmdTokens.size() > 1 ? cmdTokens.subList(1, cmdTokens.size()) : List.of();

            // Check for background execution (&) as last token
            boolean background = false;
            if (!cmdTokens.isEmpty() && cmdTokens.get(cmdTokens.size() - 1).equals("&")) {
                cmdTokens = new ArrayList<>(cmdTokens); // make mutable copy
                cmdTokens.remove(cmdTokens.size() - 1);
                background = true;
                cmd = cmdTokens.isEmpty() ? "" : cmdTokens.get(0);
                cmdArgs = cmdTokens.size() > 1 ? cmdTokens.subList(1, cmdTokens.size()) : List.of();
            }

            // Set up stdout/stderr redirection for builtins
            PrintStream originalOut = System.out;
            PrintStream originalErr = System.err;
            if (stdoutFile != null) {
                File outFile = new File(stdoutFile);
                if (!outFile.isAbsolute()) outFile = new File(currentDir, stdoutFile);
                System.setOut(new PrintStream(new FileOutputStream(outFile, appendStdout)));
            }
            if (stderrFile != null) {
                File errFile = new File(stderrFile);
                if (!errFile.isAbsolute()) errFile = new File(currentDir, stderrFile);
                System.setErr(new PrintStream(new FileOutputStream(errFile, appendStderr)));
            }

            try {
                if (cmdTokens.contains("|")) {
                    // Pipeline: split on | and connect stdout → stdin through a pipe
                    List<List<String>> segments = new ArrayList<>();
                    List<String> seg = new ArrayList<>();
                    for (String t : cmdTokens) {
                        if (t.equals("|")) {
                            if (!seg.isEmpty()) { segments.add(seg); seg = new ArrayList<>(); }
                        } else {
                            seg.add(t);
                        }
                    }
                    if (!seg.isEmpty()) segments.add(seg);

                    // Check if every segment has a valid command
                    boolean anyCommandNotFound = false;
                    for (List<String> s : segments) {
                        if (s.isEmpty()) continue;
                        String segmentCmd = s.get(0);
                        if (findInPath(segmentCmd) == null) {
                            System.out.println(segmentCmd + ": command not found");
                            anyCommandNotFound = true;
                            break;
                        }
                    }

                    if (!anyCommandNotFound && !segments.isEmpty()) {
                        List<ProcessBuilder> pbs = new ArrayList<>();
                        for (List<String> s : segments) {
                            ProcessBuilder pb = new ProcessBuilder(s);
                            pb.directory(new File(currentDir));
                            if (stderrFile != null) {
                                File errFile = new File(stderrFile);
                                if (!errFile.isAbsolute()) errFile = new File(currentDir, stderrFile);
                                pb.redirectError(appendStderr
                                    ? ProcessBuilder.Redirect.appendTo(errFile)
                                    : ProcessBuilder.Redirect.to(errFile));
                            } else {
                                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            }
                            pbs.add(pb);
                        }

                        // The first command in the pipeline inherits stdin
                        pbs.get(0).redirectInput(ProcessBuilder.Redirect.INHERIT);

                        // Apply stdout redirect to the last command in the pipeline
                        ProcessBuilder lastPb = pbs.get(pbs.size() - 1);
                        if (stdoutFile != null) {
                            File outFile = new File(stdoutFile);
                            if (!outFile.isAbsolute()) outFile = new File(currentDir, stdoutFile);
                            lastPb.redirectOutput(appendStdout
                                ? ProcessBuilder.Redirect.appendTo(outFile)
                                : ProcessBuilder.Redirect.to(outFile));
                        } else {
                            lastPb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        }

                        // startPipeline wires each process's stdout to the next's stdin
                        List<Process> procs = ProcessBuilder.startPipeline(pbs);

                        if (background) {
                            // Recycle: use max existing job num + 1, or 1 if table is empty
                            int maxNum = 0;
                            for (Job j : bgJobs) if (j.num() > maxNum) maxNum = j.num();
                            int jobNum = maxNum + 1;
                            String cmdStr = String.join(" ", cmdTokens);
                            Process lastProc = procs.get(procs.size() - 1);
                            bgJobs.add(new Job(jobNum, lastProc, cmdStr));
                            originalOut.println("[" + jobNum + "] " + lastProc.pid());
                        } else {
                            // Wait for the last process (it finishes when its input is exhausted)
                            procs.get(procs.size() - 1).waitFor();
                        }
                    }
                } else {
                switch (cmd) {
                    case "exit" -> {
                        int code = cmdArgs.isEmpty() ? 0 : Integer.parseInt(cmdArgs.get(0).trim());
                        System.exit(code);
                    }
                    case "echo" -> System.out.println(String.join(" ", cmdArgs));
                    case "pwd" -> System.out.println(currentDir);
                    case "jobs" -> {
                        // Show all tracked jobs in job-number order (running and done interleaved)
                        List<Job> toRemove = new ArrayList<>();
                        int total = bgJobs.size();
                        for (int i = 0; i < total; i++) {
                            Job job = bgJobs.get(i);
                            boolean alive = job.process().isAlive();
                            // + = most recent, - = second most recent, ' ' = others
                            char marker = (i == total - 1) ? '+' : (i == total - 2) ? '-' : ' ';
                            String status = alive ? "Running" : "Done";
                            String suffix = alive ? " &" : "";
                            System.out.println("[" + job.num() + "]" + marker + "  "
                                + String.format("%-24s", status)
                                + job.command() + suffix);
                            if (!alive) toRemove.add(job);
                        }
                        // Reap completed jobs — remove from table after display
                        bgJobs.removeAll(toRemove);
                    }
                    case "cd" -> {
                        String target = cmdArgs.isEmpty() ? "~" : cmdArgs.get(0);
                        String originalTarget = target;
                        // Handle ~ as home directory
                        if (target.equals("~") || target.isEmpty()) {
                            target = System.getenv("HOME");
                        } else if (target.startsWith("~/")) {
                            target = System.getenv("HOME") + target.substring(1);
                        }
                        File dir = new File(target);
                        // Resolve relative paths against currentDir
                        if (!dir.isAbsolute()) {
                            dir = new File(currentDir, target);
                        }
                        dir = dir.getCanonicalFile();
                        if (dir.isDirectory()) {
                            currentDir = dir.getAbsolutePath();
                            System.setProperty("user.dir", currentDir);
                        } else {
                            System.out.println("cd: " + originalTarget + ": No such file or directory");
                        }
                    }
                    case "type" -> {
                        String arg = cmdArgs.isEmpty() ? "" : cmdArgs.get(0);
                        if (BUILTINS.contains(arg)) {
                            System.out.println(arg + " is a shell builtin");
                        } else {
                            String path = findInPath(arg);
                            if (path != null) {
                                System.out.println(arg + " is " + path);
                            } else {
                                System.out.println(arg + ": not found");
                            }
                        }
                    }
                    default -> {
                        String execPath = findInPath(cmd);
                        if (execPath != null) {
                            ProcessBuilder pb = new ProcessBuilder(cmdTokens);
                            pb.directory(new File(currentDir));
                            // Configure stdout/stderr redirection
                            if (stdoutFile != null) {
                                File outFile = new File(stdoutFile);
                                if (!outFile.isAbsolute()) outFile = new File(currentDir, stdoutFile);
                                pb.redirectOutput(appendStdout
                                    ? ProcessBuilder.Redirect.appendTo(outFile)
                                    : ProcessBuilder.Redirect.to(outFile));
                            } else {
                                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                            }
                            if (stderrFile != null) {
                                File errFile = new File(stderrFile);;
                                if (!errFile.isAbsolute()) errFile = new File(currentDir, stderrFile);
                                pb.redirectError(appendStderr
                                    ? ProcessBuilder.Redirect.appendTo(errFile)
                                    : ProcessBuilder.Redirect.to(errFile));
                            } else {
                                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            }
                            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            Process process = pb.start();
                            if (background) {
                                // Recycle: use max existing job num + 1, or 1 if table is empty
                                int maxNum = 0;
                                for (Job j : bgJobs) if (j.num() > maxNum) maxNum = j.num();
                                int jobNum = maxNum + 1;
                                String cmdStr = String.join(" ", cmdTokens);
                                bgJobs.add(new Job(jobNum, process, cmdStr));
                                originalOut.println("[" + jobNum + "] " + process.pid());
                            } else {
                                process.waitFor();
                            }
                        } else {
                            System.out.println(cmd + ": command not found");
                        }
                    }
                }
                } // end else (non-pipeline)
            } finally {
                // Restore System.out/err if we redirected them
                if (stdoutFile != null) {
                    System.out.flush();
                    System.setOut(originalOut);
                }
                if (stderrFile != null) {
                    System.err.flush();
                    System.setErr(originalErr);
                }
            }
        }
    }

    /**
     * Prints Done lines for any completed background jobs and removes them from the table.
     * Markers are assigned by position in the current bgJobs list.
     */
    private static void reapDoneJobs(List<Job> bgJobs, PrintStream out) {
        List<Job> toRemove = new ArrayList<>();
        int total = bgJobs.size();
        for (int i = 0; i < total; i++) {
            Job job = bgJobs.get(i);
            if (!job.process().isAlive()) {
                char marker = (i == total - 1) ? '+' : (i == total - 2) ? '-' : ' ';
                out.println("[" + job.num() + "]" + marker + "  "
                    + String.format("%-24s", "Done")
                    + job.command());
                toRemove.add(job);
            }
        }
        bgJobs.removeAll(toRemove);
    }

    /**
     * Parses a shell command line into tokens, handling single/double quotes and backslash escaping.
     * - Single-quoted content is treated entirely literally (no escaping).
     * - Double-quoted content preserves spaces; \\ and \" are the only escape sequences.
     * - Outside quotes: \ escapes the next character literally.
     * - Adjacent quoted/unquoted segments are concatenated into one token.
     */
    private static List<String> parseArgs(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        boolean escaped = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inSingleQuote) {
                // Inside single quotes: everything is literal, no escaping
                if (c == '\'') {
                    inSingleQuote = false;
                } else {
                    current.append(c);
                }
            } else if (inDoubleQuote) {
                // Inside double quotes: \\ → \, \" → ", all other \ sequences keep the \
                if (c == '\\') {
                    // peek at next char
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);
                        if (next == '\\' || next == '"') {
                            current.append(next);
                            i++; // consume next char
                        } else {
                            current.append(c); // keep the backslash literally
                        }
                    } else {
                        current.append(c);
                    }
                } else if (c == '"') {
                    inDoubleQuote = false;
                } else {
                    current.append(c);
                }
            } else if (escaped) {
                // Previous char was \: treat this char literally
                current.append(c);
                escaped = false;
            } else {
                if (c == '\\') {
                    escaped = true;        // next char will be literal
                } else if (c == '\'') {
                    inSingleQuote = true;
                } else if (c == '"') {
                    inDoubleQuote = true;
                } else if (c == ' ' || c == '\t') {
                    if (current.length() > 0) {
                        args.add(current.toString());
                        current.setLength(0);
                    }
                } else {
                    current.append(c);
                }
            }
        }
        if (current.length() > 0) {
            args.add(current.toString());
        }
        return args;
    }

    private static String findInPath(String cmd) {
        if (cmd.contains("/") || cmd.contains("\\")) {
            File f = new File(cmd);
            if (!f.isAbsolute()) {
                f = new File(System.getProperty("user.dir"), cmd);
            }
            if (f.isFile() && f.canExecute()) {
                return f.getAbsolutePath();
            }
            return null;
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isEmpty()) return null;
        for (String dir : pathEnv.split(File.pathSeparator)) {
            File file = new File(dir, cmd);
            if (file.isFile() && file.canExecute()) {
                return file.getAbsolutePath();
            }
        }
        return null;
    }
}
