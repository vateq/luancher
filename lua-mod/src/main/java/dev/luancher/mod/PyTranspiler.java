package dev.luancher.mod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PyCode: translates a Python script into Lua that runs on the normal Luancher runtime.
 *
 * <p>Every statement is written on the same line number as in the .py file, so Lua errors ("pvp.py:12: ...")
 * point at the right Python line. Runtime helpers live in pyrt.lua (the {@code __py} table).</p>
 *
 * <p>Supported: def (defaults, *args, keyword arguments for functions of the same file), lambda, class (single
 * inheritance, __init__, super(), __str__), if/elif/else, while, for (range, lists, dicts, strings, enumerate,
 * zip, items), break, continue, return, global, nonlocal, try/except/else/finally, raise, assert, del, pass,
 * import / from-import (Lua modules through require), lists, dicts, tuples, slices, list and dict comprehensions,
 * f-strings with format specs, "%" formatting, conditional expressions, chained comparisons, in / not in,
 * is / is not, ** and //. Lists, tuples and strings are indexed from 0 (negative indexes count from the end).
 * Not supported: with, yield / generators, async, set literals, bitwise operators, the walrus operator.</p>
 */
public final class PyTranspiler {

    /** A translation error; {@link #line} is the Python line. */
    public static final class PyError extends RuntimeException {
        public final int line;
        PyError(int line, String msg) { super(msg); this.line = line; }
    }

    /** Translates; throws {@link PyError} with a line number when the code cannot be translated. */
    public static String toLua(String source) {
        return new PyTranspiler(source).run();
    }

    // ================================================================== lexer

    private enum T { NAME, NUM, STR, OP, END }

    private static final class Tok {
        final T type; final String text; final int line;
        boolean fstring, raw;          // strings
        Tok(T type, String text, int line) { this.type = type; this.text = text; this.line = line; }
        public String toString() { return type == T.END ? "end of line" : "'" + text + "'"; }
    }

    private static final class Line {
        final int indent, first, last; final List<Tok> toks;
        Line(int indent, int first, int last, List<Tok> toks) { this.indent = indent; this.first = first; this.last = last; this.toks = toks; }
    }

    private static final String[] OPS = {
        "**=", "//=", ">>=", "<<=", "...", "->", "**", "//", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=", "&=", "|=",
        "^=", "<<", ">>", ":=", "+", "-", "*", "/", "%", "<", ">", "=", "(", ")", "[", "]", "{", "}", ",", ":", ".", ";", "@",
        "~", "&", "|", "^"
    };

    private final String src;
    private final List<Line> lines = new ArrayList<>();
    private int lineCount;

    private PyTranspiler(String source) {
        String s = source.replace("\r\n", "\n").replace('\r', '\n');
        if (!s.isEmpty() && s.charAt(0) == '﻿') s = s.substring(1);
        this.src = s;
    }

    private void lex() {
        int i = 0, n = src.length(), line = 1;
        int depth = 0;
        List<Tok> cur = new ArrayList<>();
        int curIndent = 0, curFirst = 1;
        boolean atLineStart = true;
        while (i <= n) {
            if (atLineStart && depth == 0) {
                // measure indentation; skip blank and comment-only lines
                int col = 0, j = i;
                while (j < n && (src.charAt(j) == ' ' || src.charAt(j) == '\t')) { col += src.charAt(j) == '\t' ? 8 - col % 8 : 1; j++; }
                if (j >= n) { i = n + 1; break; }
                char c = src.charAt(j);
                if (c == '\n') { i = j + 1; line++; continue; }
                if (c == '#') { while (j < n && src.charAt(j) != '\n') j++; i = j; continue; }
                curIndent = col; curFirst = line; i = j; atLineStart = false;
            }
            if (i >= n) {
                if (!cur.isEmpty()) { lines.add(new Line(curIndent, curFirst, line, cur)); cur = new ArrayList<>(); }
                break;
            }
            char c = src.charAt(i);
            if (c == '\n') {
                if (depth > 0) { line++; i++; continue; }
                lines.add(new Line(curIndent, curFirst, line, cur));
                cur = new ArrayList<>();
                line++; i++; atLineStart = true;
                continue;
            }
            if (c == ' ' || c == '\t') { i++; continue; }
            if (c == '#') { while (i < n && src.charAt(i) != '\n') i++; continue; }
            if (c == '\\' && i + 1 < n && src.charAt(i + 1) == '\n') { i += 2; line++; continue; }
            // strings (with prefixes)
            int p = i;
            while (p < n && p - i < 2 && "rRbBuUfF".indexOf(src.charAt(p)) >= 0) p++;
            if (p < n && (src.charAt(p) == '"' || src.charAt(p) == '\'') && (p == i || !Character.isLetterOrDigit(src.charAt(p - 1)) || "rRbBuUfF".indexOf(src.charAt(p - 1)) >= 0)) {
                String prefix = src.substring(i, p).toLowerCase();
                boolean ok = prefix.matches("[rbuf]{0,2}");
                if (ok) {
                    char q = src.charAt(p);
                    boolean triple = p + 2 < n && src.charAt(p + 1) == q && src.charAt(p + 2) == q;
                    int start = p + (triple ? 3 : 1), j = start;
                    int startLine = line;
                    StringBuilder raw = new StringBuilder();
                    while (true) {
                        if (j >= n) throw new PyError(startLine, "this string is never closed");
                        char d = src.charAt(j);
                        if (d == '\\' && j + 1 < n) { raw.append(d).append(src.charAt(j + 1)); if (src.charAt(j + 1) == '\n') line++; j += 2; continue; }
                        if (triple) {
                            if (d == q && j + 2 < n && src.charAt(j + 1) == q && src.charAt(j + 2) == q) { j += 3; break; }
                        } else {
                            if (d == q) { j++; break; }
                            if (d == '\n') throw new PyError(startLine, "this string is never closed (use \"\"\" for text over several lines)");
                        }
                        if (d == '\n') line++;
                        raw.append(d);
                        j++;
                    }
                    Tok t = new Tok(T.STR, raw.toString(), startLine);
                    t.fstring = prefix.contains("f");
                    t.raw = prefix.contains("r");
                    cur.add(t);
                    i = j;
                    continue;
                }
            }
            if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                cur.add(new Tok(T.NAME, src.substring(i, j), line));
                i = j;
                continue;
            }
            if (Character.isDigit(c) || (c == '.' && i + 1 < n && Character.isDigit(src.charAt(i + 1)))) {
                int j = i;
                if (c == '0' && j + 1 < n && "xXoObB".indexOf(src.charAt(j + 1)) >= 0) {
                    j += 2;
                    while (j < n && (Character.isLetterOrDigit(src.charAt(j)) || src.charAt(j) == '_')) j++;
                } else {
                    while (j < n && (Character.isDigit(src.charAt(j)) || src.charAt(j) == '_' || src.charAt(j) == '.')) j++;
                    if (j < n && (src.charAt(j) == 'e' || src.charAt(j) == 'E')) {
                        j++;
                        if (j < n && (src.charAt(j) == '+' || src.charAt(j) == '-')) j++;
                        while (j < n && Character.isDigit(src.charAt(j))) j++;
                    }
                }
                cur.add(new Tok(T.NUM, src.substring(i, j).replace("_", ""), line));
                i = j;
                continue;
            }
            String op = null;
            for (String o : OPS) if (src.startsWith(o, i)) { op = o; break; }
            if (op == null) throw new PyError(line, "unexpected character '" + c + "'");
            if (op.equals("(") || op.equals("[") || op.equals("{")) depth++;
            if (op.equals(")") || op.equals("]") || op.equals("}")) depth = Math.max(0, depth - 1);
            cur.add(new Tok(T.OP, op, line));
            i += op.length();
        }
        lineCount = Math.max(line, 1);
        if (depth > 0 && !lines.isEmpty()) throw new PyError(lines.get(lines.size() - 1).first, "a bracket ( [ { is never closed");
    }

    // ================================================================== output (one Lua line per Python line)

    private String[] out;

    private void emit(int line, String text) {
        if (text.isEmpty()) return;
        int l = Math.max(1, Math.min(line, out.length - 1));
        if (out[l] == null || out[l].isEmpty()) out[l] = text;
        else out[l] = out[l] + " " + text;
    }

    // ================================================================== statements (tree)

    private abstract static class Stmt { int line, last; }
    private static final class Simple extends Stmt { String lua; Set<String> binds = new LinkedHashSet<>(); Set<String> globals = new LinkedHashSet<>(); boolean isReturn, isBreak, isContinue; }
    private static final class If extends Stmt { List<String> conds = new ArrayList<>(); List<Integer> condLines = new ArrayList<>(); List<List<Stmt>> bodies = new ArrayList<>(); List<Stmt> orelse; int elseLine; }
    private static final class While extends Stmt { String cond; List<Stmt> body; }
    private static final class For extends Stmt { String head; String preBody = ""; Set<String> binds = new LinkedHashSet<>(); List<Stmt> body; }
    private static final class Def extends Stmt { String name; String target; List<String> params = new ArrayList<>(); String prologue = ""; List<Stmt> body; boolean method; String decorated = ""; }
    private static final class ClassDef extends Stmt { String name; String base; List<Stmt> body; String decorated = ""; }
    private static final class Try extends Stmt { List<Stmt> body; String excName; List<Stmt> handler; int handlerLine; List<Stmt> orelse; int elseLine; List<Stmt> fin; int finLine; }

    // ================================================================== parser state

    private List<Tok> toks;
    private int pos;
    private int curLine;
    private final Map<String, List<String>> funcParams = new HashMap<>();   // top-level defs and classes (for keyword arguments)
    private final Set<String> bound = new HashSet<>();                    // every name the script binds anywhere
    private String curClass, curSelf;
    private int tmpCounter;

    private static final Set<String> LUA_KEYWORDS = Set.of("and", "break", "do", "else", "elseif", "end", "false", "for", "function",
        "if", "in", "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while", "goto");

    private static final Set<String> BUILTINS = Set.of("len", "str", "int", "float", "bool", "range", "list", "dict", "tuple", "abs", "min",
        "max", "sum", "sorted", "reversed", "enumerate", "zip", "isinstance", "round", "type", "repr", "chr", "ord", "any", "all",
        "hasattr", "getattr", "setattr", "map", "filter", "input", "callable", "divmod", "hex", "format", "set", "iter", "next",
        "Exception", "ValueError", "TypeError", "KeyError", "IndexError", "RuntimeError", "AttributeError", "ZeroDivisionError",
        "StopIteration", "NotImplementedError", "AssertionError");

    private String run() {
        lex();
        out = new String[lineCount + 2];
        prescan();
        pos = 0;
        List<Stmt> body = parseBlock(0, 0, lines.size(), null);
        emitBlock(body, false, null);
        StringBuilder sb = new StringBuilder();
        // line 1 also loads the runtime (same line, so line numbers stay the same)
        String first = out[1] == null ? "" : out[1];
        out[1] = "local __py = __pyruntime();" + (first.isEmpty() ? "" : " " + first);
        for (int i = 1; i < out.length; i++) {
            if (i > 1) sb.append('\n');
            if (out[i] != null) sb.append(out[i]);
        }
        return sb.toString();
    }

    /** Names bound anywhere, and the parameters of top-level functions and classes (for keyword arguments). */
    private void prescan() {
        for (Line l : lines) {
            List<Tok> t = l.toks;
            for (int i = 0; i < t.size(); i++) {
                Tok k = t.get(i);
                if (k.type != T.NAME) continue;
                boolean next = i + 1 < t.size();
                if ((k.text.equals("def") || k.text.equals("class")) && next && t.get(i + 1).type == T.NAME) bound.add(t.get(i + 1).text);
                if ((k.text.equals("for") || k.text.equals("import") || k.text.equals("as") || k.text.equals("global")) && next && t.get(i + 1).type == T.NAME) bound.add(t.get(i + 1).text);
                if (next && t.get(i + 1).type == T.OP && t.get(i + 1).text.matches("=|\\+=|-=|\\*=|/=|:") && i == 0) bound.add(k.text);
            }
            // simple "a, b = ..." targets
            if (!t.isEmpty() && t.get(0).type == T.NAME) {
                for (int i = 0; i < t.size(); i++) {
                    Tok k = t.get(i);
                    if (k.type == T.OP && k.text.equals("=")) {
                        for (int j = 0; j < i; j++) if (t.get(j).type == T.NAME) bound.add(t.get(j).text);
                        break;
                    }
                    if (k.type == T.OP && !k.text.equals(",")) break;
                }
            }
            if (l.indent == 0 && t.size() > 2 && t.get(0).text.equals("def") && t.get(1).type == T.NAME) funcParams.put(t.get(1).text, paramNames(t, 2, false));
        }
        // classes: the parameters of __init__ without self
        String cls = null; int clsIndent = 0;
        for (Line l : lines) {
            List<Tok> t = l.toks;
            if (cls != null && l.indent <= clsIndent) cls = null;
            if (t.size() > 1 && t.get(0).text.equals("class") && t.get(1).type == T.NAME) { cls = t.get(1).text; clsIndent = l.indent; funcParams.putIfAbsent(cls, new ArrayList<>()); }
            else if (cls != null && t.size() > 2 && t.get(0).text.equals("def") && t.get(1).text.equals("__init__")) funcParams.put(cls, paramNames(t, 2, true));
        }
    }

    private static List<String> paramNames(List<Tok> t, int open, boolean dropFirst) {
        List<String> names = new ArrayList<>();
        int depth = 0;
        boolean expectName = true;
        for (int i = open; i < t.size(); i++) {
            Tok k = t.get(i);
            if (k.type == T.OP && (k.text.equals("(") || k.text.equals("[") || k.text.equals("{"))) { depth++; if (depth == 1) expectName = true; continue; }
            if (k.type == T.OP && (k.text.equals(")") || k.text.equals("]") || k.text.equals("}"))) { depth--; if (depth == 0) break; continue; }
            if (depth != 1) continue;
            if (k.type == T.OP && k.text.equals(",")) { expectName = true; continue; }
            if (expectName && k.type == T.NAME) { names.add(k.text); expectName = false; }
            else if (k.type == T.OP && (k.text.equals("*") || k.text.equals("**"))) { names.add("*"); expectName = false; }
        }
        if (dropFirst && !names.isEmpty()) names.remove(0);
        return names;
    }

    // ---------------------------------------------------------------- blocks

    private int li;   // index into lines while parsing blocks

    private List<Stmt> parseBlock(int indent, int from, int to, Line header) {
        List<Stmt> body = new ArrayList<>();
        li = from;
        while (li < to) {
            Line l = lines.get(li);
            if (l.indent < indent) break;
            if (l.indent > indent) throw new PyError(l.first, "unexpected indent");
            Stmt s = parseStatement(l, indent);
            if (s != null) body.add(s);
        }
        if (body.isEmpty() && header != null) throw new PyError(header.first, "expected an indented block after this line");
        return body;
    }

    /** Parses the block under a compound statement header (or the code after its ':' on the same line). */
    private List<Stmt> childBlock(Line header, int headerIndent, int afterColon) {
        if (afterColon < header.toks.size()) {
            // "if x: y" on one line
            Line inline = new Line(headerIndent + 1, header.first, header.last, header.toks.subList(afterColon, header.toks.size()));
            List<Stmt> body = new ArrayList<>();
            for (List<Tok> part : splitSemicolons(inline.toks)) {
                Line pl = new Line(inline.indent, inline.first, inline.last, part);
                int save = li;
                Stmt s = parseSimpleLine(pl);
                li = save;
                if (s != null) body.add(s);
            }
            li++;
            return body;
        }
        li++;
        if (li >= lines.size() || lines.get(li).indent <= headerIndent) throw new PyError(header.last, "expected an indented block after this line");
        int childIndent = lines.get(li).indent;
        int end = li;
        while (end < lines.size() && lines.get(end).indent >= childIndent) end++;
        // stop at a line that dedents below the child indent but above the header (bad indentation)
        List<Stmt> body = parseBlock(childIndent, li, end, header);
        li = end;
        return body;
    }

    private static List<List<Tok>> splitSemicolons(List<Tok> t) {
        List<List<Tok>> parts = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < t.size(); i++) {
            if (t.get(i).type == T.OP && t.get(i).text.equals(";")) { if (i > start) parts.add(t.subList(start, i)); start = i + 1; }
        }
        if (start < t.size()) parts.add(t.subList(start, t.size()));
        return parts;
    }

    private Stmt parseStatement(Line l, int indent) {
        Tok first = l.toks.get(0);
        String kw = first.type == T.NAME ? first.text : "";
        curLine = l.first;
        switch (kw) {
            case "if": return parseIf(l, indent);
            case "while": {
                setLine(l);
                expect("while");
                While w = new While();
                w.line = l.first;
                w.cond = cond(expr());
                expectOp(":");
                w.body = childBlock(l, indent, pos);
                w.last = lastLine(w.body, l.last);
                return w;
            }
            case "for": return parseFor(l, indent);
            case "def": return parseDef(l, indent, "");
            case "class": return parseClass(l, indent, "");
            case "try": return parseTry(l, indent);
            case "with": throw new PyError(l.first, "'with' is not supported in PyCode");
            case "async": throw new PyError(l.first, "async is not supported in PyCode");
            case "elif": case "else": case "except": case "finally":
                throw new PyError(l.first, "'" + kw + "' without a matching " + (kw.equals("elif") || kw.equals("else") ? "if" : "try"));
            default:
                if (first.type == T.OP && first.text.equals("@")) return parseDecorated(l, indent);
                Stmt s = null;
                List<List<Tok>> parts = splitSemicolons(l.toks);
                if (parts.size() == 1) { s = parseSimpleLine(l); li++; return s; }
                Simple joined = new Simple();
                joined.line = l.first; joined.last = l.last;
                StringBuilder sb = new StringBuilder();
                for (List<Tok> part : parts) {
                    Simple p = (Simple) parseSimpleLine(new Line(l.indent, l.first, l.last, part));
                    if (p == null) continue;
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(p.lua);
                    joined.binds.addAll(p.binds);
                    joined.globals.addAll(p.globals);
                }
                joined.lua = sb.toString();
                li++;
                return joined;
        }
    }

    private static int lastLine(List<Stmt> body, int fallback) {
        return body == null || body.isEmpty() ? fallback : Math.max(fallback, body.get(body.size() - 1).last);
    }

    private Stmt parseIf(Line l, int indent) {
        If s = new If();
        s.line = l.first;
        setLine(l);
        expect("if");
        s.conds.add(cond(expr()));
        s.condLines.add(l.first);
        expectOp(":");
        s.bodies.add(childBlock(l, indent, pos));
        s.last = lastLine(s.bodies.get(0), l.last);
        while (li < lines.size() && lines.get(li).indent == indent) {
            Line n = lines.get(li);
            Tok f = n.toks.get(0);
            if (f.type == T.NAME && f.text.equals("elif")) {
                setLine(n);
                expect("elif");
                s.conds.add(cond(expr()));
                s.condLines.add(n.first);
                expectOp(":");
                List<Stmt> b = childBlock(n, indent, pos);
                s.bodies.add(b);
                s.last = lastLine(b, n.last);
            } else if (f.type == T.NAME && f.text.equals("else")) {
                setLine(n);
                expect("else");
                expectOp(":");
                s.elseLine = n.first;
                s.orelse = childBlock(n, indent, pos);
                s.last = lastLine(s.orelse, n.last);
                break;
            } else break;
        }
        return s;
    }

    private Stmt parseFor(Line l, int indent) {
        setLine(l);
        expect("for");
        For f = new For();
        f.line = l.first;
        List<String> names = new ArrayList<>();
        boolean paren = peekOp("(");
        if (paren) pos++;
        do {
            Tok t = next();
            if (t.type != T.NAME) throw new PyError(t.line, "expected a variable name after 'for'");
            names.add(luaName(t.text));
        } while (acceptOp(","));
        if (paren) expectOp(")");
        expect("in");
        int iterStart = pos;
        Ex it = exprList();
        expectOp(":");
        // the loop runs on hidden variables and copies them to the names, so the names keep their value after the loop (like Python)
        List<String> hidden = new ArrayList<>();
        for (String n : names) { f.binds.add(n); hidden.add("__" + n + (++tmpCounter)); }
        String vars = String.join(", ", hidden);
        String copy = String.join(", ", names) + " = " + vars;
        if (it.callName != null && it.callName.equals("range") && !bound.contains("range") && names.size() == 1 && it.callArgs.size() >= 1 && it.callArgs.size() <= 3 && !it.hasStar) {
            List<Ex> a = it.callArgs;
            String start = a.size() == 1 ? "0" : a.get(0).lua;
            String stop = a.size() == 1 ? a.get(0).lua : a.get(1).lua;
            String step = a.size() == 3 ? a.get(2).lua : null;
            if (step == null) f.head = "for " + vars + " = " + start + ", (" + stop + ") - 1 do";
            // A step can be an expression (e.g. 2 ** 2). Let the runtime evaluate it once,
            // handle either direction and reject zero before the loop starts.
            else f.head = "for " + vars + " in __py.range_iter(" + start + ", " + stop + ", " + step + ") do";
        } else if (it.callName != null && (it.callName.equals("enumerate") || it.callName.equals("zip")) && !bound.contains(it.callName) && names.size() >= 2) {
            f.head = "for " + vars + " in __py." + it.callName + "(" + joinArgs(it.callArgs) + ") do";
        } else if (it.attrName != null && it.attrName.equals("items") && it.callArgs != null && it.callArgs.isEmpty() && names.size() == 2) {
            f.head = "for " + vars + " in __py.items(" + it.attrObj + ") do";
        } else if (names.size() == 1) {
            f.head = "for " + vars + " in __py.iter(" + it.lua + ") do";
        } else {
            String tmp = "__t" + (++tmpCounter);
            f.head = "for " + tmp + " in __py.iter(" + it.lua + ") do";
            f.preBody = "local " + vars + " = __py.unpack(" + tmp + ")";
        }
        f.preBody = (f.preBody.isEmpty() ? "" : f.preBody + " ") + copy;
        f.body = childBlock(l, indent, pos);
        f.last = lastLine(f.body, l.last);
        return f;
    }

    private Stmt parseDecorated(Line l, int indent) {
        // @decorator lines, then def or class: name = decorator(name)
        List<String> decos = new ArrayList<>();
        while (li < lines.size() && lines.get(li).toks.get(0).type == T.OP && lines.get(li).toks.get(0).text.equals("@")) {
            Line d = lines.get(li);
            setLine(d);
            pos = 1;
            Ex deco = expr();
            // @obj.method (no call): the method bound to obj, e.g. @Services.RunService.Heartbeat.Connect
            decos.add(!deco.callLike && deco.attrObj != null ? "__py.bind(" + deco.attrObj + ", \"" + deco.attrName + "\")" : deco.lua);
            li++;
        }
        if (li >= lines.size()) throw new PyError(l.first, "a decorator must be followed by def or class");
        Line target = lines.get(li);
        String kw = target.toks.get(0).text;
        StringBuilder wrap = new StringBuilder();
        for (int i = decos.size() - 1; i >= 0; i--) wrap.append(decos.get(i)).append("\u0000");
        if (kw.equals("def")) return parseDef(target, indent, wrap.toString());
        if (kw.equals("class")) return parseClass(target, indent, wrap.toString());
        throw new PyError(target.first, "a decorator must be followed by def or class");
    }

    private Stmt parseDef(Line l, int indent, String decorators) {
        setLine(l);
        expect("def");
        Tok nameTok = next();
        if (nameTok.type != T.NAME) throw new PyError(nameTok.line, "expected a function name after 'def'");
        Def d = new Def();
        d.line = l.first;
        d.name = luaName(nameTok.text);
        d.method = curClass != null;
        d.target = d.method ? curClass + "." + d.name : d.name;
        expectOp("(");
        StringBuilder pro = new StringBuilder();
        String star = null;
        if (!peekOp(")")) {
            do {
                if (peekOp(")")) break;
                if (acceptOp("*")) {
                    Tok n = next();
                    if (n.type == T.OP && n.text.equals(",")) { pos--; continue; }   // keyword-only marker
                    star = luaName(n.text);
                    continue;
                }
                if (acceptOp("**")) throw new PyError(l.first, "**kwargs is not supported in PyCode (keyword arguments arrive as a table in the last parameter)");
                Tok n = next();
                if (n.type != T.NAME) throw new PyError(n.line, "expected a parameter name");
                String pn = luaName(n.text);
                if (acceptOp(":")) skipAnnotation();
                d.params.add(pn);
                if (acceptOp("=")) {
                    Ex def = expr();
                    pro.append("if ").append(pn).append(" == nil then ").append(pn).append(" = ").append(def.lua).append(" end ");
                }
            } while (acceptOp(","));
        }
        expectOp(")");
        if (acceptOp("->")) skipAnnotation();
        expectOp(":");
        if (star != null) {
            d.params.add("...");
            pro.append("local ").append(star).append(" = __py.list({...}) ");
        }
        d.prologue = pro.toString().trim();
        String saveClass = curClass, saveSelf = curSelf;
        if (d.method && !d.params.isEmpty()) curSelf = d.params.get(0);
        String methodClass = curClass;
        curClass = null;   // nested defs are not methods
        String clsForSuper = methodClass;
        superClass = clsForSuper;
        // A parameter named range or list only shadows that builtin in this body and nested defs.
        Set<String> shadowed = new HashSet<>();
        for (String param : d.params) if (bound.add(param)) shadowed.add(param);
        if (star != null && bound.add(star)) shadowed.add(star);
        try {
            d.body = childBlock(l, indent, pos);
        } finally {
            bound.removeAll(shadowed);
        }
        superClass = null;
        curClass = saveClass; curSelf = saveSelf;
        d.last = lastLine(d.body, l.last);
        d.decorated = decorators;
        return d;
    }

    private String superClass;

    private void skipAnnotation() {
        int depth = 0;
        while (pos < toks.size()) {
            Tok t = toks.get(pos);
            if (t.type == T.OP && (t.text.equals("(") || t.text.equals("[") || t.text.equals("{"))) depth++;
            else if (t.type == T.OP && (t.text.equals(")") || t.text.equals("]") || t.text.equals("}"))) { if (depth == 0) return; depth--; }
            else if (depth == 0 && t.type == T.OP && (t.text.equals(",") || t.text.equals("=") || t.text.equals(":"))) return;
            pos++;
        }
    }

    private Stmt parseClass(Line l, int indent, String decorators) {
        setLine(l);
        expect("class");
        Tok nameTok = next();
        if (nameTok.type != T.NAME) throw new PyError(nameTok.line, "expected a class name");
        ClassDef c = new ClassDef();
        c.line = l.first;
        c.name = luaName(nameTok.text);
        if (acceptOp("(")) {
            if (!peekOp(")")) {
                Ex b = expr();
                c.base = b.lua.equals("__py.Exception") || b.lua.equals("object") ? null : b.lua;
                while (acceptOp(",")) expr();
            }
            expectOp(")");
        }
        expectOp(":");
        String save = curClass;
        curClass = c.name;
        c.body = childBlock(l, indent, pos);
        curClass = save;
        c.last = lastLine(c.body, l.last);
        c.decorated = decorators;
        return c;
    }

    private Stmt parseTry(Line l, int indent) {
        setLine(l);
        expect("try");
        expectOp(":");
        Try t = new Try();
        t.line = l.first;
        t.body = childBlock(l, indent, pos);
        t.last = lastLine(t.body, l.last);
        while (li < lines.size() && lines.get(li).indent == indent) {
            Line n = lines.get(li);
            String k = n.toks.get(0).text;
            setLine(n);
            if (k.equals("except")) {
                pos = 1;
                String name = null;
                if (!peekOp(":")) {
                    expr();   // the exception type: every error is caught
                    if (pos < toks.size() && toks.get(pos).type == T.NAME && toks.get(pos).text.equals("as")) { pos++; name = luaName(next().text); }
                }
                expectOp(":");
                List<Stmt> h = childBlock(n, indent, pos);
                if (t.handler == null) { t.handler = h; t.excName = name; t.handlerLine = n.first; }
                else throw new PyError(n.first, "PyCode supports one 'except' per try (it catches every error); check the error inside it");
                t.last = lastLine(h, n.last);
            } else if (k.equals("else") && t.handler != null && t.orelse == null) {
                pos = 1;
                expectOp(":");
                t.elseLine = n.first;
                t.orelse = childBlock(n, indent, pos);
                t.last = lastLine(t.orelse, n.last);
            } else if (k.equals("finally")) {
                pos = 1;
                expectOp(":");
                t.finLine = n.first;
                t.fin = childBlock(n, indent, pos);
                t.last = lastLine(t.fin, n.last);
                break;
            } else break;
        }
        if (t.handler == null && t.fin == null) throw new PyError(l.first, "try needs an except or finally");
        return t;
    }

    // ---------------------------------------------------------------- simple statements

    private Stmt parseSimpleLine(Line l) {
        setLine(l);
        Simple s = new Simple();
        s.line = l.first;
        s.last = l.last;
        Tok f = toks.get(0);
        String kw = f.type == T.NAME ? f.text : "";
        switch (kw) {
            case "pass": pos++; s.lua = ""; endOfLine(); return s;
            case "break": pos++; s.lua = "break"; s.isBreak = true; endOfLine(); return s;
            case "continue": pos++; s.lua = "continue"; s.isContinue = true; endOfLine(); return s;
            case "return": {
                pos++;
                s.isReturn = true;
                if (atEnd()) s.lua = "do return end";
                else s.lua = "do return " + exprListLua() + " end";
                endOfLine();
                return s;
            }
            case "global": case "nonlocal": {
                pos++;
                do { s.globals.add(luaName(next().text)); } while (acceptOp(","));
                s.lua = "";
                endOfLine();
                return s;
            }
            case "import": {
                pos++;
                StringBuilder sb = new StringBuilder();
                do {
                    String mod = dottedName();
                    String as = mod.contains(".") ? mod.substring(mod.lastIndexOf('.') + 1) : mod;
                    if (pos < toks.size() && toks.get(pos).text.equals("as")) { pos++; as = next().text; }
                    as = luaName(as);
                    s.binds.add(as);
                    sb.append(as).append(" = __py.import(\"").append(mod).append("\") ");
                } while (acceptOp(","));
                s.lua = sb.toString().trim();
                endOfLine();
                return s;
            }
            case "from": {
                pos++;
                String mod = dottedName();
                expect("import");
                boolean paren = acceptOp("(");
                String tmp = "__m" + (++tmpCounter);
                StringBuilder sb = new StringBuilder("local " + tmp + " = __py.import(\"" + mod + "\")");
                if (acceptOp("*")) {
                    sb.append(" __py.import_all(").append(tmp).append(", _G)");
                } else {
                    do {
                        if (paren && peekOp(")")) break;
                        String name = next().text;
                        String as = name;
                        if (pos < toks.size() && toks.get(pos).text.equals("as")) { pos++; as = next().text; }
                        as = luaName(as);
                        s.binds.add(as);
                        sb.append(" ").append(as).append(" = ").append(tmp).append(index(name));
                    } while (acceptOp(","));
                }
                if (paren) expectOp(")");
                s.lua = "do " + sb + " end";
                // names must be visible after the do-block: assign without local (hoisted locals or globals)
                endOfLine();
                return s;
            }
            case "raise": {
                pos++;
                if (atEnd()) s.lua = "__py.reraise()";
                else {
                    Ex e = expr();
                    if (pos < toks.size() && toks.get(pos).text.equals("from")) { pos++; expr(); }
                    s.lua = "__py.raise(" + e.lua + ")";
                }
                endOfLine();
                return s;
            }
            case "assert": {
                pos++;
                Ex c = expr();
                String msg = acceptOp(",") ? expr().lua : "\"assertion failed\"";
                s.lua = "if not (" + cond(c) + ") then __py.raise(" + msg + ") end";
                endOfLine();
                return s;
            }
            case "del": {
                pos++;
                StringBuilder sb = new StringBuilder();
                do {
                    Ex t = postfix();
                    if (t.subObj != null) sb.append("__py.delitem(").append(t.subObj).append(", ").append(t.subKey).append(") ");
                    else if (t.attrObj != null) sb.append(t.attrRaw).append(" = nil ");
                    else sb.append(t.lua).append(" = nil ");
                } while (acceptOp(","));
                s.lua = sb.toString().trim();
                endOfLine();
                return s;
            }
            default:
        }
        // expression or assignment
        List<Ex> targets = new ArrayList<>();
        Ex first = exprListAllowStar();
        if (acceptOp(":")) {          // annotated assignment "x: int = 5"
            skipAnnotation();
            if (!acceptOp("=")) { s.lua = ""; endOfLine(); return s; }
            Ex value = exprList();
            s.lua = assign(List.of(first), value, s);
            endOfLine();
            return s;
        }
        Tok op = pos < toks.size() ? toks.get(pos) : null;
        if (op != null && op.type == T.OP && op.text.equals("=")) {
            targets.add(first);
            Ex value = null;
            while (acceptOp("=")) {
                Ex e = exprListAllowStar();
                if (pos < toks.size() && toks.get(pos).text.equals("=")) targets.add(e);
                else value = e;
            }
            s.lua = assign(targets, value, s);
            endOfLine();
            return s;
        }
        if (op != null && op.type == T.OP && op.text.length() >= 2 && op.text.endsWith("=") && !op.text.equals("==") && !op.text.equals("!=")
            && !op.text.equals("<=") && !op.text.equals(">=")) {
            pos++;
            String bop = op.text.substring(0, op.text.length() - 1);
            Ex value = exprList();
            Ex combined = binary(bop, first, value);
            s.lua = assign(List.of(first), combined, s);
            endOfLine();
            return s;
        }
        endOfLine();
        if (first.isString && first.lua.startsWith("\"")) { s.lua = ""; return s; }   // docstring
        if (first.callLike) s.lua = first.lua;
        else if (first.lua.startsWith("__py.") || first.lua.contains("(")) s.lua = "local _ = " + first.lua;
        else s.lua = "local _ = " + first.lua;
        return s;
    }

    private String assign(List<Ex> targets, Ex value, Simple s) {
        StringBuilder sb = new StringBuilder();
        if (targets.size() > 1) {
            String tmp = "__v" + (++tmpCounter);
            sb.append("local ").append(tmp).append(" = ").append(value.lua);
            for (Ex t : targets) sb.append(" ").append(assignOne(t, new Ex(tmp), s));
            return sb.toString();
        }
        return assignOne(targets.get(0), value, s);
    }

    private String assignOne(Ex t, Ex value, Simple s) {
        if (t.tupleItems != null) {
            // a, b = value
            boolean allNames = true;
            for (Ex e : t.tupleItems) if (!e.isName) allNames = false;
            if (allNames) {
                List<String> names = new ArrayList<>();
                for (Ex e : t.tupleItems) { names.add(e.lua); s.binds.add(e.lua); }
                if (value.tupleItems != null) return String.join(", ", names) + " = " + joinArgs(value.tupleItems);
                // Lua's protected calls already return the status and results separately.
                if (("pcall".equals(value.callName) || "xpcall".equals(value.callName)) && !bound.contains(value.callName)) {
                    return String.join(", ", names) + " = " + value.lua;
                }
                return String.join(", ", names) + " = __py.unpack(" + value.lua + ")";
            }
            String tmp = "__u" + (++tmpCounter);
            StringBuilder sb = new StringBuilder("local " + tmp + " = " + (value.tupleItems != null ? "{" + joinArgs(value.tupleItems) + "}" : "__py.tolist(" + value.lua + ")"));
            for (int i = 0; i < t.tupleItems.size(); i++) sb.append(" ").append(assignOne(t.tupleItems.get(i), new Ex(tmp + "[" + (i + 1) + "]"), s));
            return sb.toString();
        }
        if (t.isName) { s.binds.add(t.lua); return t.lua + " = " + value.lua; }
        if (t.subObj != null) {
            if (t.subKeyIsStringLit) return t.subObj + "[" + t.subKey + "] = " + value.lua;
            return "__py.setitem(" + t.subObj + ", " + t.subKey + ", " + value.lua + ")";
        }
        if (t.attrObj != null) return t.attrRaw + " = " + value.lua;
        throw new PyError(curLine, "cannot assign to this expression");
    }

    private String dottedName() {
        StringBuilder sb = new StringBuilder(next().text);
        while (acceptOp(".")) sb.append('.').append(next().text);
        return sb.toString();
    }

    // ================================================================== expressions

    /** An expression as Lua code plus what the emitter needs to know about it. */
    private static final class Ex {
        String lua;
        boolean isBool, isNumber, isString, isName, callLike, hasStar;
        String pyName;              // the Python name of a plain name
        String callName;            // f(...) with a plain name
        List<Ex> callArgs;          // its positional arguments
        String attrObj, attrName;   // obj.name (also for obj.name(...))
        String attrRaw;             // obj.name as plain Lua (for assignments)
        String subObj, subKey;      // obj[key]
        boolean subKeyIsStringLit;
        List<Ex> tupleItems;        // a, b
        String boolOp; Ex left, right; Ex notOf;
        Ex(String lua) { this.lua = lua; }
    }

    private void setLine(Line l) { toks = l.toks; pos = 0; curLine = l.first; }
    private boolean atEnd() { return pos >= toks.size() || (toks.get(pos).type == T.OP && toks.get(pos).text.equals(";")); }
    private Tok peek() { return pos < toks.size() ? toks.get(pos) : new Tok(T.END, "", curLine); }
    private Tok next() {
        if (pos >= toks.size()) throw new PyError(lastTokLine(), "the line ends too early");
        return toks.get(pos++);
    }
    private int lastTokLine() { return toks.isEmpty() ? curLine : toks.get(toks.size() - 1).line; }
    private boolean peekOp(String op) { Tok t = peek(); return t.type == T.OP && t.text.equals(op); }
    private boolean peekName(String n) { Tok t = peek(); return t.type == T.NAME && t.text.equals(n); }
    private boolean acceptOp(String op) { if (peekOp(op)) { pos++; return true; } return false; }
    private void expectOp(String op) {
        Tok t = peek();
        if (!(t.type == T.OP && t.text.equals(op))) throw new PyError(t.type == T.END ? lastTokLine() : t.line, "expected '" + op + "' but found " + t);
        pos++;
    }
    private void expect(String name) {
        Tok t = peek();
        if (!(t.type == T.NAME && t.text.equals(name))) throw new PyError(t.type == T.END ? lastTokLine() : t.line, "expected '" + name + "' but found " + t);
        pos++;
    }
    private void endOfLine() {
        if (pos < toks.size()) { Tok t = toks.get(pos); throw new PyError(t.line, "unexpected " + t); }
    }

    private String exprListLua() {
        Ex e = exprList();
        return e.tupleItems != null ? joinArgs(e.tupleItems) : e.lua;
    }

    /** a, b, c (a tuple) or a single expression. */
    private Ex exprList() {
        Ex first = expr();
        if (!peekOp(",")) return first;
        List<Ex> items = new ArrayList<>();
        items.add(first);
        while (acceptOp(",")) {
            if (atEnd() || peekOp("=") || peekOp(":") || peekOp(")")) break;
            items.add(expr());
        }
        Ex t = new Ex("__py.list({" + joinArgs(items) + "})");
        t.tupleItems = items;
        return t;
    }

    private Ex exprListAllowStar() { return exprList(); }

    private Ex expr() {
        if (peekName("lambda")) return lambda();
        Ex a = orExpr();
        if (peekName("if")) {
            pos++;
            Ex c = orExpr();
            expect("else");
            Ex b = expr();
            return new Ex("__py.ifelse(" + cond(c) + ", function() return " + a.lua + " end, function() return " + b.lua + " end)");
        }
        return a;
    }

    private Ex lambda() {
        expect("lambda");
        List<String> params = new ArrayList<>();
        StringBuilder pro = new StringBuilder();
        while (!peekOp(":")) {
            if (acceptOp("*")) { Tok n = next(); params.add("..."); pro.append("local ").append(luaName(n.text)).append(" = __py.list({...}) "); }
            else {
                String p = luaName(next().text);
                params.add(p);
                if (acceptOp("=")) pro.append("if ").append(p).append(" == nil then ").append(p).append(" = ").append(expr().lua).append(" end ");
            }
            if (!acceptOp(",")) break;
        }
        expectOp(":");
        Ex body = expr();
        Ex e = new Ex("function(" + String.join(", ", params) + ") " + pro + "return " + body.lua + " end");
        return e;
    }

    private Ex orExpr() {
        Ex a = andExpr();
        while (peekName("or")) {
            pos++;
            Ex b = andExpr();
            // as a value, Python's "or" gives the first truthy operand (0, "" and [] are false): a helper keeps that
            Ex r = new Ex(a.isBool && b.isBool ? "(" + a.lua + " or " + b.lua + ")"
                : "(function() local __x = " + a.lua + " if __py.truth(__x) then return __x end return " + b.lua + " end)()");
            r.boolOp = "or"; r.left = a; r.right = b;
            r.isBool = a.isBool && b.isBool;
            a = r;
        }
        return a;
    }

    private Ex andExpr() {
        Ex a = notExpr();
        while (peekName("and")) {
            pos++;
            Ex b = notExpr();
            Ex r = new Ex(a.isBool && b.isBool ? "(" + a.lua + " and " + b.lua + ")"
                : "(function() local __x = " + a.lua + " if not __py.truth(__x) then return __x end return " + b.lua + " end)()");
            r.boolOp = "and"; r.left = a; r.right = b;
            r.isBool = a.isBool && b.isBool;
            a = r;
        }
        return a;
    }

    private Ex notExpr() {
        if (peekName("not")) {
            pos++;
            Ex a = notExpr();
            Ex r = new Ex("(not " + cond(a) + ")");
            r.isBool = true;
            r.notOf = a;
            return r;
        }
        return comparison();
    }

    /** Lua code for an expression used as a condition (Python truthiness: 0, "", [] and {} are false). */
    private String cond(Ex e) {
        if (e.isBool) return e.lua;
        if (e.boolOp != null) return "(" + cond(e.left) + " " + e.boolOp + " " + cond(e.right) + ")";
        return "__py.truth(" + e.lua + ")";
    }

    private Ex comparison() {
        Ex a = bitOr();
        List<String> parts = new ArrayList<>();
        Ex left = a;
        while (true) {
            Tok t = peek();
            String op = null;
            boolean negIn = false, isNot = false;
            if (t.type == T.OP && (t.text.equals("<") || t.text.equals(">") || t.text.equals("==") || t.text.equals("!=") || t.text.equals("<=") || t.text.equals(">="))) { op = t.text; pos++; }
            else if (t.type == T.NAME && t.text.equals("in")) { op = "in"; pos++; }
            else if (t.type == T.NAME && t.text.equals("not") && pos + 1 < toks.size() && toks.get(pos + 1).text.equals("in")) { op = "in"; negIn = true; pos += 2; }
            else if (t.type == T.NAME && t.text.equals("is")) {
                pos++;
                if (peekName("not")) { pos++; isNot = true; }
                op = "is";
            }
            if (op == null) break;
            Ex right = bitOr();
            String c;
            switch (op) {
                case "in": c = (negIn ? "not " : "") + "__py.contains(" + right.lua + ", " + left.lua + ")"; break;
                case "is": c = left.lua + (isNot ? " ~= " : " == ") + right.lua; break;
                case "==": c = simpleEq(left, right) ? left.lua + " == " + right.lua : "__py.eq(" + left.lua + ", " + right.lua + ")"; break;
                case "!=": c = simpleEq(left, right) ? left.lua + " ~= " + right.lua : "not __py.eq(" + left.lua + ", " + right.lua + ")"; break;
                default: c = left.lua + " " + op + " " + right.lua;
            }
            parts.add(c);
            left = right;
        }
        if (parts.isEmpty()) return a;
        Ex r = new Ex(parts.size() == 1 ? "(" + parts.get(0) + ")" : "(" + String.join(" and ", parts) + ")");
        r.isBool = true;
        return r;
    }

    /** Comparing with a number, string, bool or None literal needs no deep compare. */
    private static boolean simpleEq(Ex a, Ex b) {
        for (Ex e : new Ex[]{a, b}) if (e.isNumber || e.isBool || (e.isString && e.lua.startsWith("\"")) || e.lua.equals("nil")) return true;
        return false;
    }

    private Ex bitOr() {
        Ex a = arith();
        Tok t = peek();
        if (t.type == T.OP && (t.text.equals("|") || t.text.equals("&") || t.text.equals("^") || t.text.equals("<<") || t.text.equals(">>")))
            throw new PyError(t.line, "bitwise operators (" + t.text + ") are not supported in PyCode");
        return a;
    }

    private Ex arith() {
        Ex a = term();
        while (peekOp("+") || peekOp("-")) {
            String op = next().text;
            a = binary(op, a, term());
        }
        return a;
    }

    private Ex term() {
        Ex a = unary();
        while (peekOp("*") || peekOp("/") || peekOp("//") || peekOp("%")) {
            String op = next().text;
            a = binary(op, a, unary());
        }
        return a;
    }

    private Ex binary(String op, Ex a, Ex b) {
        boolean nums = a.isNumber && b.isNumber;
        Ex r;
        switch (op) {
            case "+":
                if (nums) { r = new Ex("(" + a.lua + " + " + b.lua + ")"); r.isNumber = false; return r; }
                if (a.isString || b.isString) { r = new Ex("(" + strOf(a) + " .. " + strOf(b) + ")"); r.isString = false; return r; }
                return new Ex("__py.add(" + a.lua + ", " + b.lua + ")");
            case "-": return new Ex("(" + a.lua + " - " + b.lua + ")");
            case "*":
                if (nums) return new Ex("(" + a.lua + " * " + b.lua + ")");
                return new Ex("__py.mul(" + a.lua + ", " + b.lua + ")");
            case "/": return new Ex("(" + a.lua + " / " + b.lua + ")");
            case "//": return new Ex("__py.floordiv(" + a.lua + ", " + b.lua + ")");
            case "%":
                if (a.isString) return new Ex("__py.fmt(" + a.lua + ", " + b.lua + ")");
                return new Ex("__py.mod(" + a.lua + ", " + b.lua + ")");
            case "**": return new Ex("(" + a.lua + " ^ " + b.lua + ")");
            default: throw new PyError(curLine, "operator " + op + " is not supported in PyCode");
        }
    }

    private static String strOf(Ex e) { return e.isString ? e.lua : "__py.str(" + e.lua + ")"; }

    private Ex unary() {
        if (peekOp("-")) { pos++; Ex a = unary(); Ex r = new Ex("(-" + a.lua + ")"); r.isNumber = a.isNumber; return r; }
        if (peekOp("+")) { pos++; return unary(); }
        if (peekOp("~")) throw new PyError(peek().line, "bitwise operators (~) are not supported in PyCode");
        return power();
    }

    private Ex power() {
        Ex a = postfix();
        if (peekOp("**")) {
            pos++;
            Ex b = unary();
            Ex r = new Ex("(" + a.lua + " ^ " + b.lua + ")");
            r.isNumber = a.isNumber && b.isNumber;
            return r;
        }
        return a;
    }

    private Ex postfix() {
        Ex a = atom();
        while (true) {
            if (peekOp(".")) {
                pos++;
                Tok n = next();
                if (n.type != T.NAME) throw new PyError(n.line, "expected a name after '.'");
                if (peekOp("(")) {
                    pos++;
                    Args args = callArgs();
                    Ex r;
                    String obj = a.lua;
                    if (n.text.equals("__init__") && obj.startsWith("__py.super(")) r = new Ex("__py.call(" + obj + ", \"__init__\"" + args.withLeadingComma() + ")");
                    else if (isDirectModule(obj)) { args.wrapKw = obj.equals("__py"); r = new Ex(obj + index(n.text) + "(" + args.joined() + ")"); }
                    else r = new Ex("__py.call(" + obj + ", \"" + n.text + "\"" + args.withLeadingComma() + ")");
                    r.callLike = true;
                    r.attrObj = obj; r.attrName = n.text; r.callArgs = args.positional;
                    a = r;
                } else {
                    // obj.method as a value is bound to obj (like Python); fields of modules, Services and Enum are read directly
                    String raw = a.lua + index(n.text);
                    boolean direct = isDirectModule(a.lua) || a.lua.equals("Enum") || a.lua.startsWith("Enum.") || a.lua.equals("Services");
                    Ex r = new Ex(direct ? raw : "__py.attr(" + a.lua + ", \"" + n.text + "\")");
                    r.attrRaw = raw;
                    r.attrObj = a.lua; r.attrName = n.text;
                    a = r;
                }
            } else if (peekOp("(")) {
                pos++;
                a = call(a, callArgs());
            } else if (peekOp("[")) {
                pos++;
                a = subscript(a);
            } else break;
        }
        return a;
    }

    /** Services.X, Enum.X, math, string, table and os are called with '.' directly (fast path). */
    private boolean isDirectModule(String obj) {
        return obj.matches("Services\\.[A-Za-z_][A-Za-z0-9_]*") || obj.equals("math") || obj.equals("string") || obj.equals("table")
            || obj.equals("os") || obj.equals("Vector3") || obj.equals("Color3") || obj.equals("UDim2") || obj.equals("UDim")
            || obj.equals("Vector2") || obj.equals("__py");
    }

    private static String index(String name) {
        if (LUA_KEYWORDS.contains(name)) return "[\"" + name + "\"]";
        return "." + name;
    }

    private static final class Args {
        List<Ex> positional = new ArrayList<>();
        List<String[]> keywords = new ArrayList<>();
        String star;
        boolean wrapKw = true;
        String joined() {
            List<String> parts = new ArrayList<>();
            for (Ex e : positional) parts.add(e.lua);
            if (!keywords.isEmpty()) {
                StringBuilder t = new StringBuilder("{");
                for (int i = 0; i < keywords.size(); i++) {
                    if (i > 0) t.append(", ");
                    String k = keywords.get(i)[0];
                    t.append(LUA_KEYWORDS.contains(k) ? "[\"" + k + "\"]" : k).append(" = ").append(keywords.get(i)[1]);
                }
                t.append("}");
                parts.add(wrapKw ? "__py.kw(" + t + ")" : t.toString());
            }
            if (star != null) parts.add("__py.unpack(" + star + ")");
            return String.join(", ", parts);
        }
        String withLeadingComma() { String j = joined(); return j.isEmpty() ? "" : ", " + j; }
    }

    private Args callArgs() {
        Args a = new Args();
        while (!peekOp(")")) {
            if (acceptOp("*")) { a.star = expr().lua; }
            else if (acceptOp("**")) throw new PyError(curLine, "**kwargs in a call is not supported in PyCode");
            else if (peek().type == T.NAME && pos + 1 < toks.size() && toks.get(pos + 1).type == T.OP && toks.get(pos + 1).text.equals("=")) {
                String k = next().text;
                pos++;
                a.keywords.add(new String[]{k, expr().lua});
            } else {
                Ex e = expr();
                if (peekName("for")) e = comprehension("list", e, null);   // f(x for x in y)
                a.positional.add(e);
            }
            if (!acceptOp(",")) break;
        }
        expectOp(")");
        return a;
    }

    private Ex call(Ex fn, Args args) {
        Ex r;
        // keyword arguments for functions and classes of this file: put them in their places
        if (fn.isName && !args.keywords.isEmpty() && funcParams.containsKey(fn.lua)) {
            List<String> params = funcParams.get(fn.lua);
            List<String> slots = new ArrayList<>();
            for (Ex e : args.positional) slots.add(e.lua);
            for (String[] kw : args.keywords) {
                int idx = params.indexOf(luaName(kw[0]));
                if (idx < 0) throw new PyError(curLine, fn.lua + "() has no parameter '" + kw[0] + "'");
                while (slots.size() <= idx) slots.add("nil");
                slots.set(idx, kw[1]);
            }
            if (args.star != null) slots.add("__py.unpack(" + args.star + ")");
            r = new Ex(fn.lua + "(" + String.join(", ", slots) + ")");
        } else if (fn.lua.equals("__py.super")) {
            r = new Ex("__py.super(" + (superClass == null ? "nil" : superClass) + ", " + (curSelf == null ? "nil" : curSelf) + ")");
        } else {
            r = new Ex(fn.lua + "(" + args.joined() + ")");
        }
        r.callLike = true;
        if (fn.isName) { r.callName = fn.pyName; r.callArgs = args.positional; r.hasStar = args.star != null || !args.keywords.isEmpty(); }
        if (fn.lua.equals("__py.isinstance") || fn.lua.equals("__py.bool") || fn.lua.equals("__py.callable") || fn.lua.equals("__py.hasattr")
            || fn.lua.equals("__py.any") || fn.lua.equals("__py.all")) r.isBool = true;
        return r;
    }

    private Ex subscript(Ex obj) {
        // obj[a], obj[a:b], obj[a:b:c]
        Ex start = null, stop = null, step = null;
        boolean slice = false;
        if (!peekOp(":")) start = exprList();
        if (acceptOp(":")) {
            slice = true;
            if (!peekOp("]") && !peekOp(":")) stop = expr();
            if (acceptOp(":") && !peekOp("]")) step = expr();
        }
        expectOp("]");
        if (slice) {
            Ex r = new Ex("__py.slice(" + obj.lua + ", " + (start == null ? "nil" : start.lua) + ", " + (stop == null ? "nil" : stop.lua) + ", " + (step == null ? "nil" : step.lua) + ")");
            return r;
        }
        Ex r;
        if (start.isString && start.lua.startsWith("\"")) {
            r = new Ex(obj.lua + "[" + start.lua + "]");
            r.subKeyIsStringLit = true;
        } else r = new Ex("__py.getitem(" + obj.lua + ", " + start.lua + ")");
        r.subObj = obj.lua;
        r.subKey = start.lua;
        return r;
    }

    private Ex atom() {
        Tok t = next();
        switch (t.type) {
            case NUM: {
                Ex e = new Ex(number(t));
                e.isNumber = true;
                return e;
            }
            case STR: {
                Ex e = stringAtom(t);
                while (peek().type == T.STR) {          // "a" "b" are joined
                    Ex b = stringAtom(next());
                    e = new Ex("(" + e.lua + " .. " + b.lua + ")");
                    e.isString = true;
                }
                return e;
            }
            case NAME: {
                switch (t.text) {
                    case "True": { Ex e = new Ex("true"); e.isBool = true; return e; }
                    case "False": { Ex e = new Ex("false"); e.isBool = true; return e; }
                    case "None": return new Ex("nil");
                    case "lambda": pos--; return lambda();
                    case "not": pos--; return notExpr();
                    case "super": { Ex e = new Ex("__py.super"); return e; }
                    case "print": if (!bound.contains("print")) { Ex e = new Ex("__py.print"); e.isName = true; e.pyName = "print"; return e; } break;
                    default:
                }
                if (BUILTINS.contains(t.text) && !bound.contains(t.text)) {
                    Ex e = new Ex("__py." + t.text);
                    e.isName = true;
                    e.pyName = t.text;
                    return e;
                }
                Ex e = new Ex(luaName(t.text));
                e.isName = true;
                e.pyName = t.text;
                return e;
            }
            case OP: {
                switch (t.text) {
                    case "(": {
                        if (acceptOp(")")) return new Ex("__py.list({})");
                        Ex e = expr();
                        if (peekName("for")) { Ex c = comprehension("list", e, null); expectOp(")"); return c; }
                        if (peekOp(",")) {
                            List<Ex> items = new ArrayList<>();
                            items.add(e);
                            while (acceptOp(",")) { if (peekOp(")")) break; items.add(expr()); }
                            expectOp(")");
                            Ex tup = new Ex("__py.list({" + joinArgs(items) + "})");
                            tup.tupleItems = items;
                            return tup;
                        }
                        expectOp(")");
                        Ex p = new Ex("(" + e.lua + ")");
                        p.isBool = e.isBool; p.isNumber = e.isNumber; p.isString = e.isString; p.boolOp = e.boolOp; p.left = e.left; p.right = e.right;
                        return p;
                    }
                    case "[": {
                        if (acceptOp("]")) return new Ex("__py.list({})");
                        Ex first = expr();
                        if (peekName("for")) { Ex c = comprehension("list", first, null); expectOp("]"); return c; }
                        List<Ex> items = new ArrayList<>();
                        items.add(first);
                        while (acceptOp(",")) { if (peekOp("]")) break; items.add(expr()); }
                        expectOp("]");
                        return new Ex("__py.list({" + joinArgs(items) + "})");
                    }
                    case "{": {
                        if (acceptOp("}")) return new Ex("__py.dict_lit({})");
                        Ex k = expr();
                        if (!peekOp(":")) throw new PyError(t.line, "set literals are not supported in PyCode; use a list or a dict");
                        pos++;
                        Ex v = expr();
                        if (peekName("for")) { Ex c = comprehension("dict", v, k); expectOp("}"); return c; }
                        StringBuilder sb = new StringBuilder("__py.dict_lit({[" + k.lua + "] = " + v.lua);
                        while (acceptOp(",")) {
                            if (peekOp("}")) break;
                            Ex k2 = expr();
                            expectOp(":");
                            Ex v2 = expr();
                            sb.append(", [").append(k2.lua).append("] = ").append(v2.lua);
                        }
                        expectOp("}");
                        return new Ex(sb.append("})").toString());
                    }
                    case "...": return new Ex("nil");
                    default:
                }
            }
            default:
        }
        throw new PyError(t.type == T.END ? lastTokLine() : t.line, "unexpected " + t);
    }

    /** [expr for x in it if cond] or {k: v for ...}: a function that builds the list or dict. */
    private Ex comprehension(String kind, Ex value, Ex key) {
        StringBuilder head = new StringBuilder();
        StringBuilder tail = new StringBuilder();
        String acc = "__c" + (++tmpCounter);
        while (peekName("for")) {
            pos++;
            List<String> names = new ArrayList<>();
            do { names.add(luaName(next().text)); } while (acceptOp(","));
            expect("in");
            Ex it = orExpr();
            if (names.size() == 1) head.append("for ").append(names.get(0)).append(" in __py.iter(").append(it.lua).append(") do ");
            else if (it.callName != null && (it.callName.equals("enumerate") || it.callName.equals("zip"))) head.append("for ").append(String.join(", ", names)).append(" in __py.").append(it.callName).append("(").append(joinArgs(it.callArgs)).append(") do ");
            else if (it.attrName != null && it.attrName.equals("items")) head.append("for ").append(String.join(", ", names)).append(" in __py.items(").append(it.attrObj).append(") do ");
            else {
                String tmp = "__t" + (++tmpCounter);
                head.append("for ").append(tmp).append(" in __py.iter(").append(it.lua).append(") do local ").append(String.join(", ", names)).append(" = __py.unpack(").append(tmp).append(") ");
            }
            tail.append("end ");
            while (peekName("if")) {
                pos++;
                Ex c = orExpr();
                head.append("if ").append(cond(c)).append(" then ");
                tail.append("end ");
            }
        }
        String add = kind.equals("dict") ? acc + "[" + key.lua + "] = " + value.lua + " " : acc + "[#" + acc + " + 1] = " + value.lua + " ";
        String init = kind.equals("dict") ? "__py.dict_lit({})" : "__py.list({})";
        return new Ex("(function() local " + acc + " = " + init + " " + head + add + tail + "return " + acc + " end)()");
    }

    private String number(Tok t) {
        String s = t.text.toLowerCase();
        try {
            if (s.startsWith("0x")) return Long.toString(Long.parseLong(s.substring(2), 16));
            if (s.startsWith("0o")) return Long.toString(Long.parseLong(s.substring(2), 8));
            if (s.startsWith("0b")) return Long.toString(Long.parseLong(s.substring(2), 2));
        } catch (NumberFormatException e) { throw new PyError(t.line, "bad number " + t.text); }
        if (s.endsWith("j")) throw new PyError(t.line, "complex numbers are not supported");
        return s;
    }

    private Ex stringAtom(Tok t) {
        if (t.fstring) return fstring(t);
        Ex e = new Ex(luaString(t.raw ? t.text : unescape(t.text, t.line)));
        e.isString = true;
        return e;
    }

    /** f"Hi {name}, {hp:.1f} HP" -> ("Hi " .. __py.str(name) .. ", " .. __py.format(hp, ".1f") .. " HP") */
    private Ex fstring(Tok t) {
        String s = t.text;
        List<String> parts = new ArrayList<>();
        StringBuilder lit = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '{' && i + 1 < s.length() && s.charAt(i + 1) == '{') { lit.append('{'); i += 2; continue; }
            if (c == '}' && i + 1 < s.length() && s.charAt(i + 1) == '}') { lit.append('}'); i += 2; continue; }
            if (c == '{') {
                if (lit.length() > 0) { parts.add(luaString(t.raw ? lit.toString() : unescape(lit.toString(), t.line))); lit.setLength(0); }
                int depth = 0, j = i + 1;
                char quote = 0;
                int split = -1, conv = -1;
                for (; j < s.length(); j++) {
                    char d = s.charAt(j);
                    if (quote != 0) { if (d == quote) quote = 0; continue; }
                    if (d == '\'' || d == '"') { quote = d; continue; }
                    if (d == '(' || d == '[' || d == '{') depth++;
                    else if (d == ')' || d == ']' || (d == '}' && depth > 0)) depth--;
                    else if (d == '}' && depth == 0) break;
                    else if (d == '!' && depth == 0 && split < 0 && j + 1 < s.length() && s.charAt(j + 1) != '=') conv = j;
                    else if (d == ':' && depth == 0 && split < 0) split = j;
                }
                if (j >= s.length()) throw new PyError(t.line, "f-string: '{' is never closed");
                int exprEnd = conv >= 0 ? conv : (split >= 0 ? split : j);
                String inner = s.substring(i + 1, exprEnd).trim();
                boolean selfDoc = inner.endsWith("=");
                if (selfDoc) inner = inner.substring(0, inner.length() - 1).trim();
                String spec = split >= 0 ? s.substring(split + 1, j) : null;
                String cv = conv >= 0 ? s.substring(conv + 1, split >= 0 ? split : j) : null;
                String code = subExpr(inner, t.line);
                if (selfDoc) parts.add(luaString(inner + "="));
                if (cv != null && cv.equals("r")) parts.add("__py.repr(" + code + ")");
                else if (spec != null && !spec.isEmpty()) parts.add("__py.format(" + code + ", " + luaString(spec) + ")");
                else parts.add(selfDoc ? "__py.repr(" + code + ")" : "__py.str(" + code + ")");
                i = j + 1;
                continue;
            }
            lit.append(c);
            i++;
        }
        if (lit.length() > 0) parts.add(luaString(t.raw ? lit.toString() : unescape(lit.toString(), t.line)));
        Ex e = new Ex(parts.isEmpty() ? "\"\"" : parts.size() == 1 && parts.get(0).startsWith("\"") ? parts.get(0) : "(" + String.join(" .. ", parts) + ")");
        e.isString = true;
        return e;
    }

    /** Translates an expression inside an f-string with the same parser. */
    private String subExpr(String code, int line) {
        PyTranspiler sub = new PyTranspiler(code);
        sub.bound.addAll(bound);
        sub.funcParams.putAll(funcParams);
        sub.superClass = superClass;
        sub.curSelf = curSelf;
        sub.tmpCounter = tmpCounter + 1000;
        try {
            sub.lex();
        } catch (PyError e) { throw new PyError(line, "f-string: " + e.getMessage()); }
        if (sub.lines.isEmpty()) throw new PyError(line, "f-string: empty {}");
        sub.toks = sub.lines.get(0).toks;
        sub.pos = 0;
        sub.curLine = line;
        try {
            Ex e = sub.exprList();
            if (sub.pos < sub.toks.size()) throw new PyError(line, "f-string: unexpected " + sub.toks.get(sub.pos));
            tmpCounter = sub.tmpCounter;
            return e.lua;
        } catch (PyError e) { throw new PyError(line, e.getMessage()); }
    }

    private static String unescape(String s, int line) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { b.append(c); continue; }
            char d = s.charAt(++i);
            switch (d) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'r': b.append('\r'); break;
                case '0': b.append('\0'); break;
                case 'a': b.append('\u0007'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'v': b.append('\u000B'); break;
                case '\\': b.append('\\'); break;
                case '\'': b.append('\''); break;
                case '"': b.append('"'); break;
                case '\n': break;
                case 'x': {
                    if (i + 2 >= s.length() + 0 && i + 2 > s.length()) throw new PyError(line, "bad \\x escape");
                    b.append((char) Integer.parseInt(s.substring(i + 1, i + 3), 16));
                    i += 2;
                    break;
                }
                case 'u': {
                    b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                    i += 4;
                    break;
                }
                default: b.append('\\').append(d);
            }
        }
        return b.toString();
    }

    /** A Lua string literal (UTF-8 text stays as it is). */
    static String luaString(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 32 || c == 127) b.append('\\').append((int) c);
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    private static String luaName(String n) {
        if (LUA_KEYWORDS.contains(n)) return n + "_";
        return n;
    }

    private static String joinArgs(List<Ex> items) {
        List<String> p = new ArrayList<>();
        for (Ex e : items) p.add(e.lua);
        return String.join(", ", p);
    }

    // ================================================================== emitting the tree

    /**
     * Writes a block. {@code inFunction}: names assigned in it were declared local by the function header.
     * {@code loopCtx}: the current loop, to turn continue into a jump to the end of the iteration.
     */
    private void emitBlock(List<Stmt> body, boolean inFunction, LoopCtx loop) {
        for (Stmt s : body) emitStmt(s, inFunction, loop);
    }

    private static final class LoopCtx { boolean usesContinue, tryBarrier; }
    private static final LoopCtx TRY_BARRIER = new LoopCtx();
    static { TRY_BARRIER.tryBarrier = true; }
    private boolean inTry;   // return inside a try body returns a marker from the pcall'ed function

    private void emitStmt(Stmt st, boolean inFunction, LoopCtx loop) {
        if (st instanceof Simple s) {
            String lua = s.lua;
            if ((s.isBreak || s.isContinue) && loop != null && loop.tryBarrier)
                throw new PyError(s.line, "break / continue inside try is not supported in PyCode (put the try inside the loop body, around the risky call)");
            if (s.isReturn && inTry) {
                String vals = s.lua.substring("do return".length(), s.lua.length() - "end".length()).trim();
                emit(s.line, "do return __py.ret(" + vals + ") end");
                return;
            }
            if (s.isContinue) {
                if (loop == null) throw new PyError(s.line, "'continue' outside a loop");
                lua = "goto_continue";   // replaced below
                emit(s.line, "break");   // the loop body runs inside "repeat ... until true", so break = continue
                return;
            }
            if (s.isBreak) {
                if (loop == null) throw new PyError(s.line, "'break' outside a loop");
                if (loop.usesContinue) { emit(s.line, "__brk = true break"); return; }
            }
            emit(s.line, lua);
        } else if (st instanceof If s) {
            for (int i = 0; i < s.conds.size(); i++) {
                emit(s.condLines.get(i), (i == 0 ? "if " : "elseif ") + s.conds.get(i) + " then");
                emitBlock(s.bodies.get(i), inFunction, loop);
            }
            if (s.orelse != null) {
                emit(s.elseLine, "else");
                emitBlock(s.orelse, inFunction, loop);
            }
            emit(s.last, "end");
        } else if (st instanceof While s) {
            LoopCtx ctx = new LoopCtx();
            ctx.usesContinue = containsContinue(s.body);
            emit(s.line, "while " + s.cond + " do" + (ctx.usesContinue ? " local __brk = false repeat" : ""));
            emitBlock(s.body, inFunction, ctx);
            emit(s.last, ctx.usesContinue ? "until true if __brk then break end end" : "end");
        } else if (st instanceof For s) {
            LoopCtx ctx = new LoopCtx();
            ctx.usesContinue = containsContinue(s.body);
            emit(s.line, s.head + (s.preBody.isEmpty() ? "" : " " + s.preBody) + (ctx.usesContinue ? " local __brk = false repeat" : ""));
            emitBlock(s.body, inFunction, ctx);
            emit(s.last, ctx.usesContinue ? "until true if __brk then break end end" : "end");
        } else if (st instanceof Def d) {
            Set<String> locals = new LinkedHashSet<>();
            Set<String> globals = new HashSet<>();
            collectBinds(d.body, locals, globals);
            locals.removeAll(globals);
            locals.removeAll(d.params);
            StringBuilder head = new StringBuilder();
            String params = String.join(", ", d.params);
            if (d.method) head.append("function ").append(d.target).append("(").append(params).append(")");
            else if (inFunction) head.append(d.name).append(" = function(").append(params).append(")");   // declared local by the parent
            else head.append("function ").append(d.name).append("(").append(params).append(")");
            if (!locals.isEmpty()) head.append(" local ").append(String.join(", ", locals));
            if (!d.prologue.isEmpty()) head.append(" ").append(d.prologue);
            emit(d.line, head.toString());
            boolean saveTry = inTry;
            inTry = false;
            emitBlock(d.body, true, null);
            inTry = saveTry;
            String end = "end";
            if (!d.decorated.isEmpty()) {
                StringBuilder w = new StringBuilder();
                for (String deco : d.decorated.split("\u0000")) if (!deco.isEmpty()) w.append(" ").append(d.target).append(" = ").append(deco).append("(").append(d.target).append(")");
                end += w;
            }
            emit(d.last, end);
        } else if (st instanceof ClassDef c) {
            emit(c.line, c.name + " = __py.class(\"" + c.name + "\", " + (c.base == null ? "nil" : c.base) + ")");
            for (Stmt s : c.body) {
                if (s instanceof Def) emitStmt(s, false, null);
                else if (s instanceof Simple sm) {
                    if (sm.lua.isEmpty()) continue;
                    // class attributes: x = 1 -> Cls.x = 1
                    String lua = sm.lua;
                    for (String b : sm.binds) lua = lua.replaceFirst("^" + java.util.regex.Pattern.quote(b) + " = ", c.name + "." + b + " = ");
                    emit(sm.line, lua);
                } else emitStmt(s, false, null);
            }
            if (!c.decorated.isEmpty()) {
                StringBuilder w = new StringBuilder();
                for (String deco : c.decorated.split("\u0000")) if (!deco.isEmpty()) w.append(c.name).append(" = ").append(deco).append("(").append(c.name).append(") ");
                emit(c.last, w.toString().trim());
            }
        } else if (st instanceof Try t) {
            boolean returns = containsReturn(t.body) || (t.handler != null && containsReturn(t.handler));
            if (returns && !inFunction) throw new PyError(t.line, "'return' outside a function");
            String ok = "__ok" + (++tmpCounter), err = "__e" + tmpCounter;
            emit(t.line, "local " + ok + ", " + err + " = pcall(function()");
            boolean saveTry = inTry;
            inTry = true;
            emitBlock(t.body, inFunction, TRY_BARRIER);
            inTry = saveTry;
            int bodyEnd = lastLine(t.body, t.line);
            emit(bodyEnd, "end)");
            if (t.handler != null) {
                emit(t.handlerLine, "if not " + ok + " then" + (t.excName != null ? " local " + t.excName + " = __py.exception(" + err + ")" : ""));
                emitBlock(t.handler, inFunction, loop);
                if (t.orelse != null) { emit(t.elseLine, "else"); emitBlock(t.orelse, inFunction, loop); }
                emit(lastLine(t.orelse != null ? t.orelse : t.handler, t.handlerLine), "end");
            }
            if (t.fin != null) {
                emit(t.finLine, "do");
                emitBlock(t.fin, inFunction, loop);
                emit(t.last, "end");
            }
            if (t.handler == null) emit(t.last, "if not " + ok + " then __py.reraise(" + err + ") end");
            if (returns) emit(t.last, "if " + ok + " and __py.isret(" + err + ") then return __py.retval(" + err + ") end");
        }
    }

    private static boolean containsContinue(List<Stmt> body) {
        for (Stmt s : body) {
            if (s instanceof Simple sm && sm.isContinue) return true;
            if (s instanceof If i) { for (List<Stmt> b : i.bodies) if (containsContinue(b)) return true; if (i.orelse != null && containsContinue(i.orelse)) return true; }
            if (s instanceof Try t) { if (containsContinue(t.body) || (t.handler != null && containsContinue(t.handler))) return true; }
        }
        return false;
    }

    private static boolean containsReturn(List<Stmt> body) {
        for (Stmt s : body) {
            if (s instanceof Simple sm && sm.isReturn) return true;
            if (s instanceof If i) { for (List<Stmt> b : i.bodies) if (containsReturn(b)) return true; if (i.orelse != null && containsReturn(i.orelse)) return true; }
            if (s instanceof While w && containsReturn(w.body)) return true;
            if (s instanceof For f && containsReturn(f.body)) return true;
            if (s instanceof Try t && (containsReturn(t.body) || (t.handler != null && containsReturn(t.handler)))) return true;
        }
        return false;
    }

    /** Names a function body assigns (not inside nested functions), and its global / nonlocal names. */
    private static void collectBinds(List<Stmt> body, Set<String> binds, Set<String> globals) {
        for (Stmt s : body) {
            if (s instanceof Simple sm) {
                for (String b : sm.binds) if (!b.contains(".") && !b.contains("[")) binds.add(b);
                globals.addAll(sm.globals);
            } else if (s instanceof If i) {
                for (List<Stmt> b : i.bodies) collectBinds(b, binds, globals);
                if (i.orelse != null) collectBinds(i.orelse, binds, globals);
            } else if (s instanceof While w) collectBinds(w.body, binds, globals);
            else if (s instanceof For f) { binds.addAll(f.binds); collectBinds(f.body, binds, globals); }
            else if (s instanceof Def d) binds.add(d.name);
            else if (s instanceof ClassDef c) binds.add(c.name);
            else if (s instanceof Try t) {
                collectBinds(t.body, binds, globals);
                if (t.handler != null) collectBinds(t.handler, binds, globals);
                if (t.orelse != null) collectBinds(t.orelse, binds, globals);
                if (t.fin != null) collectBinds(t.fin, binds, globals);
            }
        }
    }
}
