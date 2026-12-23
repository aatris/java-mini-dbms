import java.io.*;
import java.nio.file.*;
import java.util.*;

// Runs commands on the current database.
public final class Database implements Closeable {
    public final Path root;
    public boolean exitRequested;
    private Path directory;
    private Map<String, Table> tables = new LinkedHashMap<String, Table>();
    public Database(Path root) throws IOException {
        this.root = root.toAbsolutePath().normalize(); Files.createDirectories(this.root);
    }
    private void selected() throws DBException {
        if (directory == null) throw new DBException("Select a database first with USE Dbname.");
    }
    private Table table(String name) throws DBException {
        selected(); Table table = tables.get(name);
        if (table == null) throw new DBException("Unknown table '" + name + "'.");
        return table;
    }
    public void execute(Parser.Command command, PrintWriter out) throws IOException, DBException {
        String kind = command.kind;
        if (kind.equals("database")) {
            Path path = root.resolve(command.name);
            if (Files.exists(path)) throw new DBException("Database '" + command.name + "' already exists.");
            Files.createDirectory(path); out.println("Database '" + command.name + "' created.");
        } else if (kind.equals("use")) {
            use(command.name); out.println("Using database '" + command.name + "'.");
        } else if (kind.equals("exit")) {
            // All changes and indexes are saved after each successful mutation.
            exitRequested = true; out.println("Database saved. Goodbye.");
        } else if (kind.equals("table")) {
            selected();
            if (tables.containsKey(command.name)) throw new DBException("Table '" + command.name + "' already exists.");
            Table table = Table.create(directory, command.name, command.columns, command.primaryKey);
            tables.put(command.name, table); out.println("Table '" + command.name + "' created.");
        } else if (kind.equals("describe")) {
            selected();
            if (command.name.equals("all")) {
                if (tables.isEmpty()) out.println("No tables.");
                for (Table table : tables.values()) describe(table, out);
            } else describe(table(command.name), out);
        } else if (kind.equals("insert")) {
            table(command.name).insert(command.values.toArray()); out.println("1 row inserted.");
        } else if (kind.equals("rename")) {
            table(command.name).rename(command.names); out.println("Attributes of '" + command.name + "' renamed.");
        } else if (kind.equals("select")) {
            selected(); print(new Query(command.select, tables).execute(), out);
        } else if (kind.equals("let")) {
            materialize(command, out);
        } else if (kind.equals("delete")) {
            Table table = table(command.name);
            if (command.where == null) {
                table.drop(); tables.remove(command.name); out.println("Table '" + command.name + "' and all its rows deleted.");
            } else {
                List<Table.Row> matches = mutationQuery(table, command.where).matchingRows();
                table.deleteRows(matches); out.println(matches.size() + " row(s) deleted.");
            }
        } else if (kind.equals("update")) {
            Table table = table(command.name);
            Map<Integer, Object> assignments = new LinkedHashMap<Integer, Object>();
            for (Map.Entry<String, Object> entry : command.assignments.entrySet()) {
                int column = table.column(entry.getKey());
                assignments.put(column, Values.coerce(table.columns.get(column).type, entry.getValue()));
            }
            List<Table.Row> matches = mutationQuery(table, command.where).matchingRows();
            table.updateRows(matches, assignments); out.println(matches.size() + " row(s) updated.");
        } else throw new DBException("Unsupported command '" + kind + "'.");
        out.flush();
    }
    private Query mutationQuery(Table table, Parser.Expr where) throws DBException {
        Parser.Select select = new Parser.Select(); select.tables.add(table.name);
        select.attributes.add(table.columns.get(0).name); select.where = where; return new Query(select, tables);
    }
    private void materialize(Parser.Command command, PrintWriter out) throws IOException, DBException {
        selected();
        if (tables.containsKey(command.name)) throw new DBException("Table '" + command.name + "' already exists.");
        Query.Result result = new Query(command.select, tables).execute();
        int key = -1;
        Set<String> names = new HashSet<String>();
        for (int i = 0; i < result.columns.size(); i++) {
            String name = result.columns.get(i).name;
            if (!names.add(name)) throw new DBException("LET would create duplicate attribute '" + name + "'.");
            if (name.equals(command.key)) key = i;
        }
        if (key < 0) throw new DBException("LET key '" + command.key + "' must be a selected attribute.");
        // KEY is a relational key: validate every result row before creating files.
        // Reject duplicate keys atomically rather than leave a partial LET table.
        BSTIndex validation = new BSTIndex(result.columns.get(key).type);
        for (int i = 0; i < result.rows.size(); i++) {
            Object[] row = result.rows.get(i);
            validation.insert(row[key], i);
        }
        Table created = Table.create(directory, command.name, result.columns, key);
        try {
            for (Object[] row : result.rows) created.insert(row);
            tables.put(command.name, created);
        } catch (IOException | DBException e) { created.drop(); throw e; }
        out.println("Table '" + command.name + "' created from " + result.rows.size() + " row(s); indexed by '" + command.key + "'.");
    }
    private void use(String name) throws IOException, DBException {
        Path next = root.resolve(name);
        if (!Files.isDirectory(next)) throw new DBException("Database '" + name + "' does not exist.");
        Map<String, Table> opened = new LinkedHashMap<String, Table>();
        File[] files = next.toFile().listFiles();
        if (files == null) throw new IOException("Cannot read database directory.");
        Arrays.sort(files);
        try {
            for (File file : files) {
                if (file.getName().endsWith(".tbl")) {
                    Table table = Table.open(file.toPath());
                    opened.put(table.name, table);
                }
            }
        } catch (IOException | DBException e) {
            for (Table table : opened.values()) table.close();
            throw e;
        }
        close(); tables = opened; directory = next;
    }
    private void describe(Table table, PrintWriter out) {
        out.println(table.name.toUpperCase(Locale.ROOT));
        for (int i = 0; i < table.columns.size(); i++) {
            Values.Column column = table.columns.get(i);
            out.println("  " + column.name + ": " + column.type.label
                    + (i == table.key ? " PRIMARY KEY" : ""));
        }
    }
    private void print(Query.Result result, PrintWriter out) {
        for (int i = 0; i < result.columns.size(); i++) {
            if (i > 0) out.print(" | "); out.print(result.columns.get(i).name);
        }
        out.println();
        if (result.rows.isEmpty()) { out.println("Nothing found"); return; }
        for (int row = 0; row < result.rows.size(); row++) {
            out.print((row + 1) + ". ");
            for (int col = 0; col < result.rows.get(row).length; col++) {
                if (col > 0) out.print(" | "); out.print(Values.display(result.rows.get(row)[col]));
            }
            out.println();
        }
    }
    public void close() throws IOException {
        IOException failure = null;
        for (Table table : tables.values()) {
            try { table.close(); } catch (IOException e) { failure = e; }
        }
        if (failure != null) throw failure;
    }
}

// Finds matching rows, including rows from more than one table.
class Query {
    public static final class Result {
        public final List<Values.Column> columns = new ArrayList<Values.Column>();
        public final List<Object[]> rows = new ArrayList<Object[]>();
    }
    private static final class BoundValue {
        int table = -1, column = -1;
        Object constant;
        Values.Type type;
        Object get(Object[][] rows) {
            return table < 0 ? constant : (rows[table] == null ? null : rows[table][column]);
        }
    }
    private abstract static class Condition {
        abstract boolean test(Object[][] rows);
        abstract Set<Long> candidates(int table, Object[][] rows, List<Table> tables);
    }
    private static final class Comparison extends Condition {
        BoundValue a, b;
        String op;
        boolean test(Object[][] rows) { return BSTIndex.matches(Values.compare(a.get(rows), b.get(rows)), op); }
        Set<Long> candidates(int number, Object[][] rows, List<Table> tables) {
            Table table = tables.get(number);
            if (table.key < 0) return null;
            Object value;
            String relation;
            if (a.table == number && a.column == table.key && (value = b.get(rows)) != null) relation = op;
            else if (b.table == number && b.column == table.key && (value = a.get(rows)) != null) relation = reverse(op);
            else return null;
            return new LinkedHashSet<Long>(table.keyMatches(relation, value));
        }
        private static String reverse(String op) {
            if (op.equals("<")) return ">";
            if (op.equals(">")) return "<";
            if (op.equals("<=")) return ">=";
            if (op.equals(">=")) return "<=";
            return op;
        }
    }
    private static final class BooleanCondition extends Condition {
        Condition a, b;
        boolean and;
        boolean test(Object[][] rows) { return and ? a.test(rows) && b.test(rows) : a.test(rows) || b.test(rows); }
        Set<Long> candidates(int table, Object[][] rows, List<Table> tables) {
            Set<Long> left = a.candidates(table, rows, tables), right = b.candidates(table, rows, tables);
            if (and) {
                if (left == null) return right;
                if (right == null) return left;
                left.retainAll(right); return left;
            }
            // An unrestricted OR branch requires the full in-order traversal.
            if (left == null || right == null) return null;
            left.addAll(right);
            Set<Long> ordered = new LinkedHashSet<Long>();
            for (Long offset : tables.get(table).index.inOrder()) if (left.contains(offset)) ordered.add(offset);
            return ordered;
        }
    }
    private final Parser.Select select;
    private final List<Table> tables = new ArrayList<Table>();
    private final List<BoundValue> projection = new ArrayList<BoundValue>();
    private final Condition condition;

    public Query(Parser.Select select, Map<String, Table> available) throws DBException {
        this.select = select;
        Set<String> names = new HashSet<String>();
        for (String name : select.tables) {
            Table table = available.get(name);
            if (table == null) throw new DBException("Unknown table '" + name + "'.");
            if (!names.add(name)) throw new DBException("Repeated table '" + name + "'; aliases are not supported.");
            tables.add(table);
        }
        for (String attribute : select.attributes) {
            if (!attribute.equals("*")) projection.add(reference(attribute));
        }
        condition = bind(select.where);
    }
    private BoundValue reference(String text) throws DBException {
        String attribute = text;
        BoundValue found = null;
        for (int t = 0; t < tables.size(); t++) {
            Table table = tables.get(t);
            for (int c = 0; c < table.columns.size(); c++) {
                if (table.columns.get(c).name.equals(attribute)) {
                    if (found != null) throw new DBException("Ambiguous attribute '" + text + "'.");
                    found = new BoundValue(); found.table = t; found.column = c; found.type = table.columns.get(c).type;
                }
            }
        }
        if (found == null) throw new DBException("Unknown attribute '" + text + "'.");
        return found;
    }
    private BoundValue bind(Parser.Operand operand) throws DBException {
        if (operand.reference != null) return reference(operand.reference);
        BoundValue value = new BoundValue(); value.constant = operand.constant;
        value.type = operand.constant instanceof String ? Values.Type.TEXT
                : (operand.constant instanceof Integer ? Values.Type.INTEGER : Values.Type.FLOAT);
        return value;
    }
    private Condition bind(Parser.Expr expression) throws DBException {
        if (expression == null) return null;
        if (expression.op.equals("and") || expression.op.equals("or")) {
            BooleanCondition condition = new BooleanCondition(); condition.a = bind(expression.left);
            condition.b = bind(expression.right); condition.and = expression.op.equals("and"); return condition;
        }
        Comparison condition = new Comparison(); condition.a = bind(expression.a); condition.b = bind(expression.b);
        condition.op = expression.op;
        if ((condition.a.type == Values.Type.TEXT) != (condition.b.type == Values.Type.TEXT))
            throw new DBException("Cannot compare Text with a numeric value.");
        return condition;
    }
    public List<Table.Row> matchingRows() throws IOException {
        if (tables.size() != 1) throw new IllegalStateException("Mutation queries require one table.");
        Object[][] binding = new Object[1][];
        List<Table.Row> found = new ArrayList<Table.Row>();
        Set<Long> candidates = condition == null ? null : condition.candidates(0, binding, tables);
        for (Table.Row row : tables.get(0).rows(candidates)) {
            binding[0] = row.values;
            if (condition == null || condition.test(binding)) found.add(row);
        }
        return found;
    }
    public Result execute() throws IOException {
        Result result = new Result();
        for (BoundValue value : projection) result.columns.add(tables.get(value.table).columns.get(value.column));
        walk(0, new Object[tables.size()][], result);
        return result;
    }
    private void walk(int current, Object[][] binding, Result result) throws IOException {
        if (current == tables.size()) {
            if (condition != null && !condition.test(binding)) return;
            Object[] row = new Object[projection.size()];
            for (int i = 0; i < row.length; i++) row[i] = projection.get(i).get(binding);
            result.rows.add(row); return;
        }
        Set<Long> candidates = condition == null ? null : condition.candidates(current, binding, tables);
        for (Table.Row row : tables.get(current).rows(candidates)) {
            binding[current] = row.values; walk(current + 1, binding, result);
        }
        binding[current] = null;
    }
}
