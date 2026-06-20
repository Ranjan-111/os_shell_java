import java.util.Scanner;
import java.util.Set;

public class Main {
    private static final Set<String> BUILTINS = Set.of("echo", "exit", "type");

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
                case "type" -> {
                    if (BUILTINS.contains(rest)) {
                        System.out.println(rest + " is a shell builtin");
                    } else {
                        System.out.println(rest + ": not found");
                    }
                }
                default -> System.out.println(cmd + ": command not found");
            }
        }
    }
}
