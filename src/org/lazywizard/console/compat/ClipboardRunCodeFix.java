package org.lazywizard.console.compat;

import java.awt.Toolkit;
import java.awt.datatransfer.DataFlavor;
import org.codehaus.commons.compiler.CompileException;
import org.codehaus.janino.ScriptEvaluator;
import org.lwjgl.Sys;

/** Clipboard and Janino compatibility for the modern and legacy overlays. */
public final class ClipboardRunCodeFix {
    private ClipboardRunCodeFix() {}

    public static String readClipboard() {
        String value = null;
        try {
            value = Sys.getClipboard();
        } catch (RuntimeException | LinkageError ignored) {}
        if (value == null || value.isEmpty()) {
            try {
                Object data = Toolkit.getDefaultToolkit().getSystemClipboard().getData(DataFlavor.stringFlavor);
                if (data instanceof String text) value = text;
            } catch (Exception | LinkageError ignored) {}
        }
        return normalizeClipboard(value);
    }

    public static String normalizeClipboard(String value) {
        return value == null ? "" : value.replace("\r\n", "\n").replace('\r', '\n');
    }

    public static String insert(String original, int cursor, String value) {
        if (value == null || value.isEmpty()) return original;
        return original.substring(0, cursor) + value + original.substring(cursor);
    }

    private static boolean space(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF' || c == '\u200B';
    }

    private static int skip(String s, int start) {
        while (start < s.length() && space(s.charAt(start))) start++;
        return start;
    }

    private static String unwrap(String text) {
        int start = skip(text, 0);
        if (!text.startsWith("```", start)) return text;
        int line = text.indexOf('\n', start + 3);
        if (line < 0) return text;
        String tag = text.substring(start + 3, line).trim();
        if (!tag.isEmpty() && !tag.equalsIgnoreCase("java") && !tag.equalsIgnoreCase("text")) return text;
        int end = text.length();
        while (end > line + 1 && space(text.charAt(end - 1))) end--;
        if (end < line + 4 || !text.startsWith("\n```", end - 4)) return text;
        return text.substring(line + 1, end - 3);
    }

    /** Normalize only an explicit RunCode command, never ordinary pasted Java. */
    public static String normalizeCommand(String original) {
        if (original == null || original.isEmpty()) return original;
        String text = unwrap(normalizeClipboard(original));
        int start = skip(text, 0);
        if (!text.regionMatches(true, start, "runcode", 0, 7)) return original;
        int end = start + 7;
        if (end < text.length() && !space(text.charAt(end))) return original;
        int body = skip(text, end);
        return body == text.length() ? "runcode" : "runcode " + unwrap(text.substring(body));
    }

    // Janino evaluators are single-use. Only the loader and import list are shared
    // between background preview compilation and explicit command execution.
    private record Config(ClassLoader parent, String[] imports) {}
    private static volatile Config config;

    public static void setParent(ScriptEvaluator evaluator, ClassLoader parent) {
        evaluator.setParentClassLoader(parent);
        config = new Config(parent != null ? parent : Thread.currentThread().getContextClassLoader(), new String[0]);
    }

    public static void setImports(ScriptEvaluator evaluator, String[] imports) {
        evaluator.setDefaultImports(imports);
        config = new Config(config.parent, imports.clone());
    }

    public static ScriptEvaluator freshEvaluator() {
        Config snapshot = config;
        if (snapshot == null) throw new IllegalStateException("RunCode imports have not been initialized");
        ScriptEvaluator script = new ScriptEvaluator();
        script.setReturnType(void.class);
        script.setParentClassLoader(snapshot.parent);
        script.setThrownExceptions(new Class<?>[]{Exception.class});
        script.setDefaultImports(snapshot.imports.clone());
        return script;
    }

    public static void preview(ScriptEvaluator ignored, String body) throws CompileException {
        freshEvaluator().cook(body);
    }
}
