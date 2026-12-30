package dev.luancher.mod;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Evaluate a single scalar predicate on the captured variables. No script code is evaluated. */
record BreakpointCondition(String variable, String operator, Object expected) {
    private static final Pattern FORM = Pattern.compile(
        "(not\\s+)?([A-Za-z_]\\w*)(?:\\s*(==|~=|>=|<=|>|<)\\s*(.+))?");
    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");

    static BreakpointCondition parse(String source) {
        var m = FORM.matcher(source.trim());
        if (source.length() > 256 || !m.matches() || (m.group(1) != null && m.group(3) != null))
            throw invalid();
        String op = m.group(3);
        if (op == null) return new BreakpointCondition(m.group(2), m.group(1) == null ? "truthy" : "not", null);
        String raw = m.group(4);
        Object value;
        if (NUMBER.matcher(raw).matches() && Double.isFinite(Double.parseDouble(raw))) value = Double.valueOf(raw);
        else if (raw.equals("true") || raw.equals("false")) value = Boolean.valueOf(raw);
        else if (raw.equals("nil")) value = null;
        else if (raw.length() >= 2 && (raw.startsWith("\"") || raw.startsWith("'"))
            && raw.indexOf(raw.charAt(0), 1) == raw.length() - 1) value = raw.substring(1, raw.length() - 1);
        else throw invalid();
        if (!op.equals("==") && !op.equals("~=") && !(value instanceof Double)) throw invalid();
        return new BreakpointCondition(m.group(2), op, value);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Expected a variable, not flag, or a scalar comparison such as count >= 5");
    }

    boolean matches(List<Map<String, Object>> vars) {
        Map<String, Object> match = null;
        for (var v : vars) if (variable.equals(v.get("name")) && (match == null || "local".equals(v.get("scope")))) match = v;
        if (match == null) return false;
        String type = (String) match.get("type"), raw = (String) match.get("value");
        boolean truthy = !type.equals("nil") && !(type.equals("boolean") && raw.equals("false"));
        if (operator.equals("truthy")) return truthy;
        if (operator.equals("not")) return !truthy;
        boolean equal;
        if (expected instanceof Double right && type.equals("number")) {
            double left;
            try { left = Double.parseDouble(raw); }
            catch (NumberFormatException ignored) { return false; }
            return switch (operator) {
                case ">" -> left > right;
                case "<" -> left < right;
                case ">=" -> left >= right;
                case "<=" -> left <= right;
                case "==" -> left == right;
                default -> left != right;
            };
        }
        if (!operator.equals("==") && !operator.equals("~=")) return false;
        equal = expected == null ? type.equals("nil") : expected instanceof Boolean
            ? type.equals("boolean") && raw.equals(expected.toString()) : type.equals("string") && raw.equals(expected);
        return operator.equals("==") == equal;
    }
}
