import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

// Starts the program, reads complete statements, and handles INPUT.
public class Main {
    private final Database database;
    private final Set<Path> inputFiles = new HashSet<Path>();

    public Main(Database database) {
        this.database = database;
    }

    public static void main(String[] args) {
        PrintWriter out = new PrintWriter(System.out, true);
        try (Database database = new Database(Paths.get("data"))) {
            Main program = new Main(database);
            boolean interactive = System.console() != null;
            if (interactive) {
                out.println("Database Project");
                out.println("Enter commands ending with ;  Type EXIT; to quit.");
            }
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(System.in, StandardCharsets.UTF_8));
            program.readCommands(reader, out, interactive);
        } catch (IOException e) {
            out.println("Error: " + e.getMessage());
        }
    }

    private void input(String name, String output, PrintWriter out) throws IOException, DBException {
        Path source = Paths.get(name).toRealPath();
        if (inputFiles.contains(source)) throw new DBException("Recursive INPUT is not allowed.");
        if (output != null) {
            Path destination = Paths.get(output).toAbsolutePath().normalize();
            if (source.equals(destination) || (Files.exists(destination) && Files.isSameFile(source, destination)))
                throw new DBException("INPUT and OUTPUT must be different files.");
        }

        inputFiles.add(source);
        try (BufferedReader reader = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
            if (output == null) {
                readCommands(reader, out, false);
            } else {
                try (PrintWriter result = new PrintWriter(Files.newBufferedWriter(
                        Paths.get(output), StandardCharsets.UTF_8))) {
                    readCommands(reader, result, false);
                    if (result.checkError()) throw new IOException("Could not write the output file.");
                }
                out.println("Output written to " + output + ".");
            }
        } finally {
            inputFiles.remove(source);
        }
    }

    private void execute(String statement, PrintWriter out) {
        try {
            Parser.Command command = new Parser(statement).parse();
            if (command.kind.equals("input")) input(command.input, command.output, out);
            else database.execute(command, out);
        } catch (IOException | DBException e) {
            out.println("Error: " + e.getMessage());
        }
        out.flush();
    }

    // Accept the handout's one-line INPUT file > output shorthand without ;.
    // Normal INPUT ... OUTPUT statements still wait for their final semicolon.
    private boolean shortInput(String text) {
        if (text.indexOf('\n') >= 0) return false;
        try {
            Parser.Command command = new Parser(text + ";").parse();
            return command.kind.equals("input") && command.arrowOutput;
        } catch (DBException e) {
            return false;
        }
    }

    private void readCommands(BufferedReader reader, PrintWriter out, boolean interactive) throws IOException {
        StringBuilder statement = new StringBuilder();
        boolean inString = false;
        while (!database.exitRequested) {
            if (interactive) {
                out.print(statement.length() == 0 ? "db> " : "...> ");
                out.flush();
            }
            String line = reader.readLine();
            if (line == null) break;
            for (int i = 0; i < line.length() && !database.exitRequested; i++) {
                char c = line.charAt(i);
                statement.append(c);
                if (c == '"') {
                    if (inString && i + 1 < line.length() && line.charAt(i + 1) == '"')
                        statement.append(line.charAt(++i));
                    else inString = !inString;
                } else if (c == ';' && !inString) {
                    execute(statement.toString(), out);
                    statement.setLength(0);
                }
            }
            String remaining = statement.toString().trim();
            if (!inString && remaining.equalsIgnoreCase("exit")) {
                execute("exit;", out);
                statement.setLength(0);
            } else if (interactive && !inString && remaining.toLowerCase(Locale.ROOT).startsWith("input")
                    && line.indexOf(';') < 0 && shortInput(remaining)) {
                execute(remaining + ";", out);
                statement.setLength(0);
            } else if (remaining.isEmpty()) {
                statement.setLength(0);
            } else {
                statement.append('\n');
            }
        }
        if (!database.exitRequested && statement.toString().trim().length() > 0)
            out.println("Error: incomplete statement at end of input.");
        out.flush();
    }
}
