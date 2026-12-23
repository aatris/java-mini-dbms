import java.io.*;
import java.nio.file.*;
import java.util.*;

// Each BST node stores a key and the byte position of its table record.
public class BSTIndex {
    private static class Node {
        Object key;
        long position;
        Node left, right;
        Node(Object key, long position) {
            this.key = key;
            this.position = position;
        }
    }

    private Node root;
    private final Values.Type type;

    public BSTIndex(Values.Type type) { this.type = type; }

    public void insert(Object key, long position) throws DBException {
        root = insert(root, key, position);
    }

    private Node insert(Node node, Object key, long position) throws DBException {
        if (node == null) return new Node(key, position);
        int comparison = Values.compare(key, node.key);
        if (comparison < 0) node.left = insert(node.left, key, position);
        else if (comparison > 0) node.right = insert(node.right, key, position);
        else throw new DBException("Primary key constraint: duplicate key " + Values.display(key) + ".");
        return node;
    }

    public List<Long> equal(Object key) {
        List<Long> positions = new ArrayList<Long>();
        Node node = root;
        while (node != null) {
            int comparison = Values.compare(key, node.key);
            if (comparison == 0) {
                positions.add(node.position);
                break;
            }
            node = comparison < 0 ? node.left : node.right;
        }
        return positions;
    }

    public List<Long> inOrder() { return matching(null, null); }

    public List<Long> matching(String operation, Object value) {
        if ("=".equals(operation)) return equal(value);
        List<Long> positions = new ArrayList<Long>();
        visit(root, operation, value, positions);
        return positions;
    }

    private void visit(Node node, String operation, Object value, List<Long> positions) {
        if (node == null) return;
        int comparison = operation == null ? 0 : Values.compare(node.key, value);
        if (operation == null || !(operation.equals(">") || operation.equals(">=")) || comparison > 0)
            visit(node.left, operation, value, positions);
        if (operation == null || matches(comparison, operation)) positions.add(node.position);
        if (operation == null || !(operation.equals("<") || operation.equals("<=")) || comparison < 0)
            visit(node.right, operation, value, positions);
    }

    public static boolean matches(int comparison, String operation) {
        if (operation.equals("=")) return comparison == 0;
        if (operation.equals("!=")) return comparison != 0;
        if (operation.equals("<")) return comparison < 0;
        if (operation.equals(">")) return comparison > 0;
        if (operation.equals("<=")) return comparison <= 0;
        return comparison >= 0;
    }

    public void remove(Object key) { root = remove(root, key); }

    private Node remove(Node node, Object key) {
        if (node == null) return null;
        int comparison = Values.compare(key, node.key);
        if (comparison < 0) node.left = remove(node.left, key);
        else if (comparison > 0) node.right = remove(node.right, key);
        else {
            if (node.left == null) return node.right;
            if (node.right == null) return node.left;
            Node smallest = node.right;
            while (smallest.left != null) smallest = smallest.left;
            node.key = smallest.key;
            node.position = smallest.position;
            node.right = remove(node.right, smallest.key);
        }
        return node;
    }

    public void save(Path path) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))) {
            out.writeInt(type.ordinal());
            writeNode(root, out);
        }
    }

    private void writeNode(Node node, DataOutputStream out) throws IOException {
        out.writeBoolean(node != null);
        if (node == null) return;
        Values.write(out, type, node.key);
        out.writeLong(node.position);
        writeNode(node.left, out);
        writeNode(node.right, out);
    }

    public static BSTIndex load(Path path, Values.Type type) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (in.readInt() != type.ordinal()) throw new IOException("Index type does not match the table.");
            BSTIndex index = new BSTIndex(type);
            index.root = index.readNode(in);
            return index;
        }
    }

    private Node readNode(DataInputStream in) throws IOException {
        if (!in.readBoolean()) return null;
        Node node = new Node(Values.read(in, type), in.readLong());
        node.left = readNode(in);
        node.right = readNode(in);
        return node;
    }
}
