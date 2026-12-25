import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/** Build a compact list of public signatures without initializing or invoking game classes. */
public class ApiIndex {
    static String type(Type t) {
        if (t instanceof ParameterizedType p) {
            return type(p.getRawType()) + "<" + Arrays.stream(p.getActualTypeArguments())
                    .map(ApiIndex::type).collect(Collectors.joining(", ")) + ">";
        }
        if (t instanceof Class<?> c) {
            if (c.isPrimitive()) return c.getName();
            if (c.isArray()) return type(c.getComponentType()) + "[]";
            return c.getName().substring(c.getPackageName().length() + (c.getPackageName().isEmpty() ? 0 : 1)).replace('$','.');
        }
        return t instanceof TypeVariable<?> ? t.getTypeName() : "?";
    }

    static String row(Class<?> owner, int modifiers, String name, Type result, String params) {
        return type(owner) + "\t" + (Modifier.isStatic(modifiers) ? "S" : "I") + "\t" + name + "\t" + type(result) + "\t" + params;
    }

    public static void main(String[] args) throws Exception {
        var imports = Files.readAllLines(Path.of("data/console/runcode_imports.csv")).stream()
                .map(s -> s.replace("\"", "").replace(",", "").trim()).collect(Collectors.toSet());
        var names = new TreeSet<>(List.of("java.util.List", "java.util.Map", "java.util.Set",
                "java.util.Collection", "java.lang.String", "java.lang.Math", "java.lang.System",
                "org.lazywizard.console.BaseCommand$CommandContext"));
        for (String item : imports) if (item.contains(".") && !item.endsWith("*")) names.add(item);
        try (JarFile jar = new JarFile(args[0])) {
            jar.stream().map(e -> e.getName()).filter(n -> n.startsWith("com/fs/starfarer/api/") && n.endsWith(".class"))
              .map(n -> n.substring(0,n.length()-6).replace('/','.'))
              .filter(n -> imports.contains(n.substring(0,n.lastIndexOf('.')+1) + "*") || n.endsWith("API"))
              .forEach(names::add);
        }
        var rows = new TreeSet<String>();
        for (String name : names) {
            try {
                var c = Class.forName(name, false, ApiIndex.class.getClassLoader());
                if (!Modifier.isPublic(c.getModifiers()) || c.isAnonymousClass()) continue;
                if (c.getEnclosingClass() == null && (imports.contains(name) || imports.contains(c.getPackageName()+".*")
                        || c.getPackageName().equals("java.lang"))) rows.add("@\t" + type(c));
                for (var m : c.getMethods()) {
                    if (m.isBridge() || m.isSynthetic() || m.getDeclaringClass() == Object.class) continue;
                    rows.add(row(c, m.getModifiers(), m.getName(), m.getGenericReturnType(),
                            Arrays.stream(m.getGenericParameterTypes()).map(ApiIndex::type).collect(Collectors.joining(", ", "(", ")"))));
                }
                for (var f : c.getFields()) if (!f.isSynthetic())
                    rows.add(row(c, f.getModifiers(), f.getName(), f.getGenericType(), "-"));
                for (var nested : c.getClasses()) if (Modifier.isStatic(nested.getModifiers()))
                    rows.add(row(c, nested.getModifiers(), nested.getSimpleName(), nested, "+"));
            } catch (ClassNotFoundException | LinkageError | TypeNotPresentException e) {
                System.err.println("Skipping " + name + " (" + e + ")");
            }
        }
        if (rows.stream().noneMatch(r -> r.startsWith("Global\tS\tgetSector\t"))) throw new IOException("Missing Starsector API");
        Files.write(Path.of(args[1]), rows);
        System.out.println("Indexed " + rows.size() + " public API signatures and names");
    }
}
