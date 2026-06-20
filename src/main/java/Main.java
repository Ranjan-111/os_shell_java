import java.io.File;
import java.util.Scanner;
import java.util.Set;

public class Main {
    private static final Set<String> BUILTINS = Set.of("echo", "exit", "type", "pwd");

    public static void main(String[] args) throws Exception {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print("$ ");
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) continue;

            String[] parts = input.split(" ", 2);
            String cmd = parts[0];
            String rest = parts.length > 1 ? parts[1] : "";

            switch (cmd) {
                case "exit" -> {
                    int code = rest.isEmpty() ? 0 : Integer.parseInt(rest.trim());
                    System.exit(code);
                }
                case "echo" -> System.out.println(rest);
                case "pwd" -> System.out.println(System.getProperty("user.dir"));
                case "type" -> {
                    String arg = rest.trim();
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
                        // Build the full command with arguments
                        String[] cmdArray = input.split(" ");
                        ProcessBuilder pb = new ProcessBuilder(cmdArray);
                        pb.inheritIO();
                        Process process = pb.start();
                        process.waitFor();
                    } else {
                        System.out.println(cmd + ": command not found");
                    }
                }
            }
        }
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
