import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.math.BigDecimal;

// Saves each table in its own file and keeps a separate BST index file.
public final class Table implements Closeable {
    private static final int MAGIC = 0x4D444231;
    public static final class Row {
        public final long offset;
        public final Object[] values;
        Row(long offset, Object[] values) { this.offset = offset; this.values = values; }
    }
    public final String name;
    public List<Values.Column> columns;
    public final int key;
    public BSTIndex index;
    public final Path path, indexPath;
    private RandomAccessFile file;
    private long headerSize;
    private int recordSize;

    private Table(Path path, String name, List<Values.Column> columns, int key) {
        this.path = path; this.indexPath = path.resolveSibling(name + ".idx"); this.name = name;
        this.columns = new ArrayList<Values.Column>(columns); this.key = key;
        recordSize = 1;
        for (Values.Column column : columns) recordSize += column.type.bytes;
        if (key >= 0) index = new BSTIndex(columns.get(key).type);
    }
    public static Table create(Path directory, String name, List<Values.Column> columns, int key) throws IOException {
        Path path = directory.resolve(name + ".tbl");
        Table table = new Table(path, name, columns, key);
        Files.createFile(path);
        table.file = new RandomAccessFile(path.toFile(), "rw");
        table.header(table.file); table.headerSize = table.file.getFilePointer(); table.saveIndex(); return table;
    }
    public static Table open(Path path) throws IOException, DBException {
        RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw");
        try {
            if (file.readInt() != MAGIC || file.readInt() != 1) throw new IOException("Unrecognized table file.");
            String name = file.readUTF(); int count = file.readInt();
            if (count < 1 || count > file.length() / 11) throw new IOException("Invalid schema attribute count.");
            List<Values.Column> columns = new ArrayList<Values.Column>();
            for (int i = 0; i < count; i++) {
                String column = file.readUTF(); int ordinal = file.readInt(), size = file.readInt();
                if (ordinal < 0 || ordinal >= Values.Type.values().length) throw new IOException("Invalid domain.");
                Values.Type type = Values.Type.values()[ordinal];
                if (size != type.bytes) throw new IOException("Invalid attribute size.");
                columns.add(new Values.Column(column, type));
            }
            int key = file.readInt(); int size = file.readInt();
            if (key < -1 || key >= count) throw new IOException("Invalid key attribute.");
            Table table = new Table(path, name, columns, key);
            table.file = file; table.headerSize = file.getFilePointer();
            if (size != table.recordSize || (file.length() - table.headerSize) % size != 0)
                throw new IOException("Invalid table record layout.");
            if (key >= 0) {
                if (Files.exists(table.indexPath)) table.index = BSTIndex.load(table.indexPath, columns.get(key).type);
                else table.rebuildIndex(); // Recovery only; normal indexed reads never scan the table.
            }
            return table;
        } catch (IOException | DBException e) { file.close(); throw e; }
    }
    private void header(RandomAccessFile out) throws IOException {
        out.writeInt(MAGIC); out.writeInt(1); out.writeUTF(name); out.writeInt(columns.size());
        for (Values.Column column : columns) {
            out.writeUTF(column.name); out.writeInt(column.type.ordinal()); out.writeInt(column.type.bytes);
        }
        out.writeInt(key); out.writeInt(recordSize);
    }
    public int column(String name) throws DBException {
        for (int i = 0; i < columns.size(); i++) if (columns.get(i).name.equalsIgnoreCase(name)) return i;
        throw new DBException("Unknown attribute '" + name + "' in table '" + this.name + "'.");
    }
    public Object[] checked(Object[] values) throws DBException {
        if (values.length != columns.size()) throw new DBException("Table '" + name + "' expects "
                + columns.size() + " values; received " + values.length + ".");
        Object[] checked = new Object[values.length];
        for (int i = 0; i < values.length; i++) checked[i] = Values.coerce(columns.get(i).type, values[i]);
        return checked;
    }
    public void insert(Object[] values) throws DBException, IOException {
        Object[] valid = checked(values);
        if (key >= 0 && !index.equal(valid[key]).isEmpty())
            throw new DBException("Primary key constraint: duplicate key " + Values.display(valid[key]) + ".");
        long offset = file.length();
        file.seek(offset); writeRow(valid);
        if (key >= 0) { index.insert(valid[key], offset); saveIndex(); }
    }
    private void writeRow(Object[] values) throws IOException {
        file.writeBoolean(true);
        for (int i = 0; i < columns.size(); i++) Values.write(file, columns.get(i).type, values[i]);
    }
    private Row readRow(long offset) throws IOException {
        if (offset < headerSize || (offset - headerSize) % recordSize != 0 || offset + recordSize > file.length())
            throw new IOException("Invalid record pointer for table '" + name + "'.");
        file.seek(offset);
        if (!file.readBoolean()) return null;
        Object[] values = new Object[columns.size()];
        for (int i = 0; i < values.length; i++) values[i] = Values.read(file, columns.get(i).type);
        return new Row(offset, values);
    }
    public List<Row> rows(Set<Long> candidates) throws IOException {
        List<Row> rows = new ArrayList<Row>();
        if (key >= 0) {
            // Indexed tables are read through record pointers from the BST.
            Iterable<Long> pointers = candidates == null ? index.inOrder() : candidates;
            for (long offset : pointers) {
                Row row = readRow(offset);
                if (row != null) rows.add(row);
            }
        } else {
            for (long offset = headerSize; offset < file.length(); offset += recordSize) {
                Row row = readRow(offset);
                if (row != null) rows.add(row);
            }
        }
        return rows;
    }
    public List<Long> keyMatches(String op, Object value) {
        return index.matching(op, value);
    }
    public void deleteRows(List<Row> rows) throws IOException {
        for (Row row : rows) {
            file.seek(row.offset); file.writeBoolean(false);
            if (key >= 0) index.remove(row.values[key]);
        }
        saveIndex();
    }
    public void updateRows(List<Row> matches, Map<Integer, Object> assignments) throws IOException, DBException {
        Map<Long, Object[]> replacements = new LinkedHashMap<Long, Object[]>();
        for (Row row : matches) {
            Object[] next = row.values.clone();
            for (Map.Entry<Integer, Object> assignment : assignments.entrySet()) next[assignment.getKey()] = assignment.getValue();
            replacements.put(row.offset, checked(next));
        }
        // Validate the entire resulting primary key set before the first write.
        if (key >= 0 && assignments.containsKey(key)) {
            BSTIndex keys = new BSTIndex(columns.get(key).type);
            for (Row row : rows(null)) {
                Object[] values = replacements.containsKey(row.offset) ? replacements.get(row.offset) : row.values;
                keys.insert(values[key], row.offset);
            }
        }
        for (Map.Entry<Long, Object[]> replacement : replacements.entrySet()) {
            file.seek(replacement.getKey()); writeRow(replacement.getValue());
        }
        if (key >= 0 && assignments.containsKey(key)) rebuildIndex();
    }
    public void rename(List<String> names) throws IOException, DBException {
        if (names.size() != columns.size()) throw new DBException("RENAME needs exactly " + columns.size() + " attribute names.");
        if (new HashSet<String>(names).size() != names.size()) throw new DBException("RENAME cannot create duplicate attribute names.");
        List<Row> rows = rows(null);
        List<Values.Column> renamed = new ArrayList<Values.Column>();
        for (int i = 0; i < names.size(); i++) renamed.add(new Values.Column(names.get(i), columns.get(i).type));
        Path temporary = path.resolveSibling(name + ".rename.tmp");
        List<Values.Column> old = columns;
        long newHeaderSize;
        try (RandomAccessFile out = new RandomAccessFile(temporary.toFile(), "rw")) {
            out.setLength(0); columns = renamed; header(out); newHeaderSize = out.getFilePointer();
            for (Row row : rows) {
                out.writeBoolean(true);
                for (int i = 0; i < columns.size(); i++) Values.write(out, columns.get(i).type, row.values[i]);
            }
        } catch (IOException e) { columns = old; throw e; }
        file.close();
        Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        file = new RandomAccessFile(path.toFile(), "rw"); headerSize = newHeaderSize; rebuildIndex();
    }
    private void rebuildIndex() throws IOException, DBException {
        if (key < 0) return;
        BSTIndex rebuilt = new BSTIndex(columns.get(key).type);
        for (long offset = headerSize; offset < file.length(); offset += recordSize) {
            Row row = readRow(offset);
            if (row != null) rebuilt.insert(row.values[key], offset);
        }
        index = rebuilt; saveIndex();
    }
    private void saveIndex() throws IOException { if (index != null) index.save(indexPath); }
    public void drop() throws IOException {
        close(); Files.delete(path); Files.deleteIfExists(indexPath);
    }
    public void close() throws IOException { if (file != null) { file.close(); file = null; } }
}

// Shared data types, comparisons, and file-field methods.
class Values {
    private Values() { }
    public enum Type {
        INTEGER("Integer", 4), TEXT("Text", 204), FLOAT("Float", 8);
        public final String label;
        public final int bytes;
        Type(String label, int bytes) { this.label = label; this.bytes = bytes; }
    }
    public static final class Column {
        public final String name;
        public final Type type;
        public Column(String name, Type type) { this.name = name; this.type = type; }
    }
    public static String name(String value) { return value.toLowerCase(Locale.ROOT); }
    public static boolean numeric(Object value) {
        return value instanceof Integer || value instanceof BigDecimal;
    }
    public static BigDecimal decimal(Object value) {
        return value instanceof Integer ? BigDecimal.valueOf((Integer) value) : (BigDecimal) value;
    }
    public static int compare(Object a, Object b) {
        if (numeric(a) && numeric(b)) return decimal(a).compareTo(decimal(b));
        return ((String) a).compareToIgnoreCase((String) b);
    }
    public static Object coerce(Type type, Object value) throws DBException {
        if (type == Type.INTEGER && value instanceof Integer) return value;
        if (type == Type.TEXT && value instanceof String) {
            if (((String) value).length() > 100) throw new DBException("Text exceeds 100 characters.");
            return value;
        }
        if (type == Type.FLOAT && numeric(value)) {
            BigDecimal number = decimal(value);
            if (number.scale() > 2)
                throw new DBException("Float values may have at most two decimal places.");
            if (Double.isInfinite(number.doubleValue())) throw new DBException("Float is out of range.");
            return number;
        }
        throw new DBException("Domain constraint: expected " + type.label + ", received " + display(value) + ".");
    }
    public static String display(Object value) {
        if (value instanceof BigDecimal) {
            BigDecimal n = ((BigDecimal) value).stripTrailingZeros();
            return n.toPlainString() + (n.scale() <= 0 ? ".0" : "");
        }
        return String.valueOf(value);
    }
    public static void write(DataOutput out, Type type, Object value) throws IOException {
        if (type == Type.INTEGER) out.writeInt((Integer) value);
        else if (type == Type.FLOAT) out.writeDouble(decimal(value).doubleValue());
        else {
            String text = (String) value;
            out.writeInt(text.length());
            for (int i = 0; i < 100; i++) out.writeChar(i < text.length() ? text.charAt(i) : 0);
        }
    }
    public static Object read(DataInput in, Type type) throws IOException {
        if (type == Type.INTEGER) return in.readInt();
        if (type == Type.FLOAT) return BigDecimal.valueOf(in.readDouble());
        int length = in.readInt();
        if (length < 0 || length > 100) throw new IOException("Invalid text field in table/index file.");
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            char c = in.readChar();
            if (i < length) text.append(c);
        }
        return text.toString();
    }
}
