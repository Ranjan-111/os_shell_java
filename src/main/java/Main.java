import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.Set;

public class Main {
    private static final Set<String> BUILTINS = Set.of("echo", "exit", "type", "pwd", "cd");

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        // Track CWD manually since Java can't change the OS-level working directory
        String currentDir = System.getProperty("user.dir");

        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine();
            if (input.trim().isEmpty()) continue;

            List<String> tokens = parseArgs(input);
            if (tokens.isEmpty()) continue;

            String cmd = tokens.get(0);
            List<String> cmdArgs = tokens.subList(1, tokens.size());

            switch (cmd) {
                case "exit" -> {
                    int code = cmdArgs.isEmpty() ? 0 : Integer.parseInt(cmdArgs.get(0).trim());
                    System.exit(code);
                }
                case "echo" -> System.out.println(String.join(" ", cmdArgs));
                case "pwd" -> System.out.println(currentDir);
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
                        ProcessBuilder pb = new ProcessBuilder(tokens);
                        pb.inheritIO();
                        pb.directory(new File(currentDir));
                        Process process = pb.start();
                        process.waitFor();
                    } else {
                        System.out.println(cmd + ": command not found");
                    }
                }
            }
        }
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
