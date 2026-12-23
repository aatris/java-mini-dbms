import java.math.BigDecimal;
import java.util.*;

// Reads a command using recursive descent parsing.
public final class Parser {
    public static final class Operand {
        public final String reference;
        public final Object constant;
        Operand(String reference, Object constant) { this.reference = reference; this.constant = constant; }
    }
    public static final class Expr {
        public final String op;
        public Expr left, right;
        public Operand a, b;
        Expr(String op) { this.op = op; }
    }
    public static final class Select {
        public final List<String> attributes = new ArrayList<String>();
        public final List<String> tables = new ArrayList<String>();
        public Expr where;
    }
    public static final class Command {
        public String kind, name, key, input, output;
        public boolean arrowOutput;
        public List<Values.Column> columns = new ArrayList<Values.Column>();
        public List<String> names = new ArrayList<String>();
        public List<Object> values = new ArrayList<Object>();
        public Map<String, Object> assignments = new LinkedHashMap<String, Object>();
        public Expr where;
        public Select select;
        public int primaryKey = -1;
    }
    private final List<Lexer.Token> tokens;
    private int at;
    private int comparisons;
    public Parser(String text) throws DBException { tokens = Lexer.scan(text); }
    private Lexer.Token peek() { return tokens.get(at); }
    private boolean take(String value) {
        if ((peek().kind == Lexer.Kind.WORD || peek().kind == Lexer.Kind.SYMBOL) && peek().is(value)) {
            at++; return true;
        }
        return false;
    }
    private void need(String value) throws DBException {
        if (!take(value)) throw error("expected '" + value + "'");
    }
    private DBException error(String detail) {
        return new DBException("Syntax error at character " + (peek().position + 1) + ": " + detail
                + "; found '" + peek().text + "'.");
    }
    private String identifier() throws DBException {
        Lexer.Token token = peek();
        if (token.kind != Lexer.Kind.WORD || token.text.length() > 20
                || !token.text.matches("[A-Za-z][A-Za-z0-9]{0,19}"))
            throw error("expected an identifier (letter followed by up to 19 letters/digits)");
        at++; return Values.name(token.text);
    }
    private String reference() throws DBException {
        return identifier();
    }
    private Object constant() throws DBException {
        return constant(30);
    }
    private Object constant(int textLimit) throws DBException {
        if (peek().kind == Lexer.Kind.STRING) {
            String value = peek().text; at++;
            if (value.length() > textLimit)
                throw new DBException("Text constant exceeds " + textLimit + " characters.");
            return value;
        }
        String sign = take("-") ? "-" : (take("+") ? "+" : "");
        if (peek().kind != Lexer.Kind.NUMBER) throw error("expected a numeric or quoted text constant");
        String value = sign + peek().text; at++;
        try {
            int point = value.indexOf('.');
            if (point >= 0) {
                Integer.parseInt(value.substring(0, point));
                return new BigDecimal(value);
            }
            return Integer.valueOf(value);
        } catch (NumberFormatException e) { throw new DBException("Integer is outside the signed 32-bit range."); }
    }
    private Operand operand() throws DBException {
        if (peek().kind == Lexer.Kind.WORD) return new Operand(reference(), null);
        return new Operand(null, constant());
    }
    public Command parse() throws DBException {
        Command c = new Command();
        if (take("create")) {
            if (take("database")) { c.kind = "database"; c.name = identifier(); }
            else {
                need("table"); c.kind = "table"; c.name = identifier(); need("(");
                Set<String> names = new HashSet<String>();
                do {
                    String name = identifier();
                    if (!names.add(name)) throw new DBException("Duplicate attribute '" + name + "'.");
                    Values.Type type;
                    if (take("integer")) type = Values.Type.INTEGER;
                    else if (take("text")) type = Values.Type.TEXT;
                    else if (take("float")) type = Values.Type.FLOAT;
                    else throw error("expected Integer, Text, or Float");
                    if (take("primary")) {
                        need("key");
                        if (!c.columns.isEmpty()) throw new DBException("Only the first attribute may be a PRIMARY KEY.");
                        c.primaryKey = 0;
                    }
                    c.columns.add(new Values.Column(name, type));
                } while (take(","));
                need(")");
            }
        } else if (take("use")) { c.kind = "use"; c.name = identifier(); }
        else if (take("describe")) { c.kind = "describe"; c.name = identifier(); }
        else if (take("rename")) {
            c.kind = "rename"; c.name = identifier(); need("(");
            do { c.names.add(identifier()); } while (take(","));
            need(")");
        } else if (take("insert")) {
            c.kind = "insert"; c.name = identifier(); need("values"); need("(");
            do { c.values.add(constant(100)); } while (take(","));
            need(")");
        } else if (take("update")) {
            c.kind = "update"; c.name = identifier(); need("set");
            do {
                String name = identifier(); need("=");
                if (c.assignments.containsKey(name)) throw new DBException("Repeated assignment to '" + name + "'.");
                c.assignments.put(name, constant());
            } while (take(","));
            if (take("where")) c.where = condition();
        } else if (take("delete")) {
            c.kind = "delete"; c.name = identifier();
            if (take("where")) c.where = condition();
        } else if (take("let")) {
            c.kind = "let"; c.name = identifier(); need("key"); c.key = identifier();
            c.select = select();
        } else if (peek().is("select")) { c.kind = "select"; c.select = select(); }
        else if (take("input")) {
            c.kind = "input"; c.input = filename();
            if (take("output")) c.output = filename();
            else if (take(">")) { c.arrowOutput = true; c.output = filename(); }
        } else if (take("exit")) c.kind = "exit";
        else throw error("expected a supported command");
        need(";");
        if (peek().kind != Lexer.Kind.END) throw error("unexpected text after semicolon");
        return c;
    }
    private String filename() throws DBException {
        if (peek().kind == Lexer.Kind.STRING) { String s = peek().text; at++; return s; }
        StringBuilder name = new StringBuilder();
        int previousEnd = -1;
        while (peek().kind != Lexer.Kind.END && !peek().is(";") && !peek().is(">")) {
            Lexer.Token t = peek();
            // OUTPUT is a keyword only when separated from the preceding filename.
            // The suffix in file2.output is part of the filename.
            if (t.is("output") && previousEnd >= 0 && t.position > previousEnd) break;
            if (previousEnd >= 0 && t.position > previousEnd) throw error("quote file paths containing spaces");
            name.append(t.text); previousEnd = t.position + t.text.length(); at++;
        }
        if (name.length() == 0) throw error("expected a filename");
        return name.toString();
    }
    private Select select() throws DBException {
        need("select"); Select s = new Select();
        do { s.attributes.add(reference()); } while (take(","));
        need("from");
        do { s.tables.add(identifier()); } while (take(","));
        if (take("where")) s.where = condition();
        return s;
    }
    private Expr condition() throws DBException { comparisons = 0; return or(); }
    private Expr or() throws DBException {
        Expr expression = and();
        while (take("or")) { Expr next = new Expr("or"); next.left = expression; next.right = and(); expression = next; }
        return expression;
    }
    private Expr and() throws DBException {
        Expr expression = comparison();
        while (take("and")) { Expr next = new Expr("and"); next.left = expression; next.right = comparison(); expression = next; }
        return expression;
    }
    private Expr comparison() throws DBException {
        if (++comparisons > 3) throw new DBException("A WHERE condition supports at most three comparisons.");
        Operand first = new Operand(reference(), null);
        String op = peek().text;
        if (!Arrays.asList("=", "!=", "<", ">", "<=", ">=").contains(op)) throw error("expected a relational operator");
        at++; Expr e = new Expr(op); e.a = first; e.b = operand(); return e;
    }
}

// Separates the statement into words, numbers, strings, and symbols.
class Lexer {
    public enum Kind { WORD, NUMBER, STRING, SYMBOL, END }
    public static final class Token {
        public final Kind kind;
        public final String text;
        public final int position;
        Token(Kind kind, String text, int position) {
            this.kind = kind; this.text = text; this.position = position;
        }
        public boolean is(String value) { return text.equalsIgnoreCase(value); }
    }
    public static List<Token> scan(String source) throws DBException {
        List<Token> tokens = new ArrayList<Token>();
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (Character.isWhitespace(c) || c == '\uFEFF') { i++; continue; }
            int start = i;
            if (Character.isLetter(c)) {
                i++;
                while (i < source.length() && Character.isLetterOrDigit(source.charAt(i))) i++;
                tokens.add(new Token(Kind.WORD, source.substring(start, i), start));
            } else if (Character.isDigit(c)) {
                i++;
                while (i < source.length() && Character.isDigit(source.charAt(i))) i++;
                if (i + 1 < source.length() && source.charAt(i) == '.'
                        && Character.isDigit(source.charAt(i + 1))) {
                    i++;
                    while (i < source.length() && Character.isDigit(source.charAt(i))) i++;
                }
                tokens.add(new Token(Kind.NUMBER, source.substring(start, i), start));
            } else if (c == '"') {
                char quote = c;
                StringBuilder value = new StringBuilder();
                i++;
                boolean closed = false;
                while (i < source.length()) {
                    c = source.charAt(i++);
                    if (c == quote) {
                        if (i < source.length() && source.charAt(i) == quote) {
                            value.append(quote); i++;
                        } else { closed = true; break; }
                    } else value.append(c);
                }
                if (!closed) throw new DBException("Syntax error: unterminated string.");
                tokens.add(new Token(Kind.STRING, value.toString(), start));
            } else {
                String symbol = String.valueOf(c);
                if (i + 1 < source.length()) {
                    String pair = source.substring(i, i + 2);
                    if (pair.equals("<=") || pair.equals(">=") || pair.equals("!=")) {
                        symbol = pair; i++;
                    }
                }
                tokens.add(new Token(Kind.SYMBOL, symbol, start)); i++;
            }
        }
        tokens.add(new Token(Kind.END, "<end>", source.length()));
        return tokens;
    }
}

/** An expected syntax, schema, domain, or key error in a DBMS command. */
class DBException extends Exception {
    private static final long serialVersionUID = 1L;
    public DBException(String message) { super(message); }
}
