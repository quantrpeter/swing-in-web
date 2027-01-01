package dev.swinginweb;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/**
 * Resolves a user-supplied Swing JAR (or main class) and makes sure it is on
 * the JVM classpath before the app is launched.
 *
 * {@code java -jar swinginweb.jar} ignores {@code -cp}, so when the user
 * points at their own JAR this class re-execs the JVM with an expanded
 * classpath. That keeps resource loading working for apps that go through
 * {@link ClassLoader#getSystemClassLoader()}.
 */
final class AppLauncher {

    private AppLauncher() {
    }

    /**
     * Fill in the main class from the JAR manifest when needed, then re-exec
     * if the app JARs are not yet visible to the system class loader.
     */
    static void prepare(Main.Options opts, String[] rawArgs) {
        absolutizeLaunchPaths(opts);
        applyWorkingDirectory(opts, rawArgs);
        resolveMainClass(opts);
        ensureClasspath(opts, rawArgs);
    }

    /**
     * Resolve JAR, classpath, and working-dir paths against the current
     * process directory before any re-exec changes {@code user.dir}.
     */
    private static void absolutizeLaunchPaths(Main.Options opts) {
        for (int i = 0; i < opts.jars.size(); i++) {
            opts.jars.set(i, Path.of(opts.jars.get(i)).toAbsolutePath().normalize().toString());
        }
        for (int i = 0; i < opts.classpath.size(); i++) {
            opts.classpath.set(i, absolutizeClasspath(opts.classpath.get(i)));
        }
        if (opts.workingDir != null && !opts.workingDir.isBlank()) {
            opts.workingDir = Path.of(opts.workingDir).toAbsolutePath().normalize().toString();
        }
    }

    private static void applyWorkingDirectory(Main.Options opts, String[] rawArgs) {
        if (opts.workingDir == null || opts.workingDir.isBlank()) {
            return;
        }
        Path target = Path.of(opts.workingDir);
        if (!Files.isDirectory(target)) {
            fail("Working directory not found: " + target);
        }
        Path current = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        if (current.equals(target)) {
            return;
        }
        if (System.getenv("SWINGINWEB_CWD_READY") != null) {
            fail("Working directory was not applied after re-exec: " + target
                    + " (still " + current + ")");
        }
        try {
            reExecInDirectory(target, rewritePathArgs(rawArgs));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to re-exec in working directory "
                    + target + ": " + e.getMessage(), e);
        }
        System.exit(0);
    }

    private static void reExecInDirectory(Path directory, String[] rawArgs) throws Exception {
        String java = ProcessHandle.current().info().command().orElse("java");
        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        cmd.add("-cp");
        cmd.add(absoluteClassPath());
        cmd.add(Main.class.getName());
        cmd.addAll(Arrays.asList(rawArgs));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(directory.toFile());
        pb.environment().put("SWINGINWEB_CWD_READY", "1");
        pb.inheritIO();
        System.out.println("[swinginweb] Re-executed in working directory " + directory);
        Process child = pb.start();
        int code = child.waitFor();
        System.exit(code);
    }

    /** Make path options absolute so a later working-dir re-exec still finds them. */
    static String[] rewritePathArgs(String[] args) {
        List<String> out = new ArrayList<>();
        boolean endOpts = false;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (!endOpts && "--".equals(a)) {
                endOpts = true;
                out.add(a);
                continue;
            }
            if (!endOpts && ("--jar".equals(a) || "--working-dir".equals(a) || "--cwd".equals(a)
                    || "--classpath".equals(a) || "--cp".equals(a))) {
                out.add(a);
                if (i + 1 < args.length) {
                    String value = args[++i];
                    if ("--classpath".equals(a) || "--cp".equals(a)) {
                        out.add(absolutizeClasspath(value));
                    } else {
                        out.add(Path.of(value).toAbsolutePath().normalize().toString());
                    }
                }
                continue;
            }
            if (!endOpts && !a.startsWith("-") && looksLikeJar(a)) {
                out.add(Path.of(a).toAbsolutePath().normalize().toString());
                continue;
            }
            out.add(a);
        }
        return out.toArray(String[]::new);
    }

    private static String absolutizeClasspath(String entry) {
        if (entry == null || entry.isBlank()) {
            return entry;
        }
        String[] parts = entry.split(File.pathSeparator, -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(File.pathSeparator);
            }
            String part = parts[i];
            if (part.isBlank()) {
                continue;
            }
            if (part.endsWith("/*") || part.endsWith(File.separator + "*")) {
                Path dir = Path.of(part.substring(0, part.length() - 1)).toAbsolutePath().normalize();
                sb.append(dir).append(File.separator).append('*');
            } else {
                sb.append(Path.of(part).toAbsolutePath().normalize());
            }
        }
        return sb.toString();
    }

    static void launch(Main.Options opts) {
        Thread t = new Thread(() -> {
            try {
                ClassLoader cl = ClassLoader.getSystemClassLoader();
                Thread.currentThread().setContextClassLoader(cl);
                Class<?> mainClass = Class.forName(opts.mainClass, true, cl);
                Method main = mainClass.getMethod("main", String[].class);
                main.invoke(null, (Object) opts.appArgs);
            } catch (Throwable e) {
                System.err.println("[swinginweb] Failed to launch app class: " + opts.mainClass);
                e.printStackTrace();
            }
        }, "app-main");
        t.setContextClassLoader(ClassLoader.getSystemClassLoader());
        t.start();
    }

    static boolean looksLikeJar(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".jar")) {
            return true;
        }
        Path p = Path.of(value);
        return Files.isRegularFile(p) && isJarFile(p);
    }

    static boolean looksLikeClassName(String value) {
        if (value == null || value.isBlank() || looksLikeJar(value)) {
            return false;
        }
        if (value.indexOf('/') >= 0 || value.indexOf('\\') >= 0) {
            return false;
        }
        // com.example.App or Outer$Inner — at least one identifier, dots allowed.
        return value.matches("[A-Za-z_][\\w$]*(\\.[A-Za-z_][\\w$]*)*");
    }

    private static void resolveMainClass(Main.Options opts) {
        List<Path> jars = new ArrayList<>();
        for (String jar : opts.jars) {
            Path path = Path.of(jar).toAbsolutePath().normalize();
            if (!Files.isRegularFile(path)) {
                fail("JAR not found: " + path);
            }
            if (!isJarFile(path)) {
                fail("Not a readable JAR: " + path);
            }
            jars.add(path);
            addClasspath(opts, path);
            addManifestClasspath(opts, path);
        }
        for (String entry : new ArrayList<>(opts.classpath)) {
            addClasspathEntries(opts, entry);
        }

        if (!opts.mainClassExplicit) {
            if (!jars.isEmpty()) {
                String fromManifest = readMainClass(jars.get(0));
                if (fromManifest == null || fromManifest.isBlank()) {
                    fail("JAR has no Main-Class in META-INF/MANIFEST.MF: " + jars.get(0)
                            + "\nPass the main class explicitly, for example:\n"
                            + "  ./run.sh " + jars.get(0) + " com.example.MySwingApp");
                }
                opts.mainClass = fromManifest.trim();
            }
        }

        if (opts.mainClass == null || opts.mainClass.isBlank()) {
            fail("No Swing main class to launch.");
        }
    }

    private static void ensureClasspath(Main.Options opts, String[] rawArgs) {
        List<Path> needed = resolvedEntries(opts);
        if (needed.isEmpty()) {
            return;
        }
        Set<String> have = currentClasspath();
        List<Path> missing = new ArrayList<>();
        for (Path p : needed) {
            if (!have.contains(p.toString())) {
                missing.add(p);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        if (System.getenv("SWINGINWEB_CP_READY") != null) {
            fail("App JARs are still missing from the classpath after re-exec: " + missing);
        }
        try {
            reExecWithClasspath(needed, rawArgs);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to re-exec with the app classpath: " + e.getMessage(), e);
        }
        System.exit(0);
    }

    private static void reExecWithClasspath(List<Path> extra, String[] rawArgs) throws Exception {
        String java = ProcessHandle.current().info().command().orElse("java");
        LinkedHashSet<String> cp = new LinkedHashSet<>(currentClasspath());
        for (Path p : extra) {
            cp.add(p.toString());
        }

        List<String> cmd = new ArrayList<>();
        cmd.add(java);
        cmd.add("-cp");
        cmd.add(String.join(File.pathSeparator, cp.stream().map(AppLauncher::absolutePath).toList()));
        cmd.add(Main.class.getName());
        cmd.addAll(Arrays.asList(rawArgs));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(new File(System.getProperty("user.dir", ".")));
        pb.environment().put("SWINGINWEB_CP_READY", "1");
        if (System.getenv("SWINGINWEB_CWD_READY") != null) {
            pb.environment().put("SWINGINWEB_CWD_READY", "1");
        }
        pb.inheritIO();
        System.out.println("[swinginweb] Re-executed with app classpath (" + extra.size()
                + " extra " + (extra.size() == 1 ? "entry" : "entries") + ")");
        Process child = pb.start();
        int code = child.waitFor();
        System.exit(code);
    }

    private static List<Path> resolvedEntries(Main.Options opts) {
        LinkedHashSet<Path> out = new LinkedHashSet<>();
        for (String jar : opts.jars) {
            Path path = Path.of(jar).toAbsolutePath().normalize();
            out.add(path);
            out.addAll(manifestClasspath(path));
        }
        for (String entry : opts.classpath) {
            out.addAll(expandClasspath(entry));
        }
        return new ArrayList<>(out);
    }

    private static void addClasspath(Main.Options opts, Path path) {
        String abs = path.toAbsolutePath().normalize().toString();
        if (!opts.classpath.contains(abs)) {
            opts.classpath.add(abs);
        }
    }

    private static void addManifestClasspath(Main.Options opts, Path jar) {
        for (Path p : manifestClasspath(jar)) {
            addClasspath(opts, p);
        }
    }

    private static void addClasspathEntries(Main.Options opts, String entry) {
        for (Path p : expandClasspath(entry)) {
            addClasspath(opts, p);
        }
    }

    private static List<Path> expandClasspath(String entry) {
        List<Path> out = new ArrayList<>();
        if (entry == null || entry.isBlank()) {
            return out;
        }
        for (String part : entry.split(File.pathSeparator)) {
            if (part.isBlank()) {
                continue;
            }
            if (part.endsWith("/*") || part.endsWith(File.separator + "*")) {
                Path dir = Path.of(part.substring(0, part.length() - 1)).toAbsolutePath().normalize();
                if (Files.isDirectory(dir)) {
                    try (var stream = Files.list(dir)) {
                        stream.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                                .sorted()
                                .forEach(p -> out.add(p.toAbsolutePath().normalize()));
                    } catch (IOException e) {
                        fail("Cannot list classpath directory: " + dir + " (" + e.getMessage() + ")");
                    }
                }
                continue;
            }
            Path p = Path.of(part).toAbsolutePath().normalize();
            if (!Files.exists(p)) {
                fail("Classpath entry not found: " + p);
            }
            out.add(p);
        }
        return out;
    }

    private static List<Path> manifestClasspath(Path jar) {
        List<Path> out = new ArrayList<>();
        try (JarFile jf = new JarFile(jar.toFile())) {
            Manifest mf = jf.getManifest();
            if (mf == null) {
                return out;
            }
            String cp = mf.getMainAttributes().getValue(Attributes.Name.CLASS_PATH);
            if (cp == null || cp.isBlank()) {
                return out;
            }
            Path base = jar.getParent() == null ? Path.of(".") : jar.getParent();
            for (String token : cp.split("\\s+")) {
                if (token.isBlank()) {
                    continue;
                }
                Path resolved = base.resolve(token).toAbsolutePath().normalize();
                if (Files.exists(resolved)) {
                    out.add(resolved);
                } else {
                    System.err.println("[swinginweb] Manifest Class-Path entry missing: " + resolved);
                }
            }
        } catch (IOException e) {
            fail("Cannot read JAR manifest: " + jar + " (" + e.getMessage() + ")");
        }
        return out;
    }

    private static String readMainClass(Path jar) {
        try (JarFile jf = new JarFile(jar.toFile())) {
            Manifest mf = jf.getManifest();
            if (mf == null) {
                return null;
            }
            return mf.getMainAttributes().getValue(Attributes.Name.MAIN_CLASS);
        } catch (IOException e) {
            fail("Cannot read JAR manifest: " + jar + " (" + e.getMessage() + ")");
            return null;
        }
    }

    private static boolean isJarFile(Path path) {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] magic = in.readNBytes(4);
            // ZIP local file header / empty archive / spanned marker
            return magic.length >= 2 && magic[0] == 'P' && magic[1] == 'K';
        } catch (IOException e) {
            return false;
        }
    }

    private static Set<String> currentClasspath() {
        LinkedHashSet<String> have = new LinkedHashSet<>();
        String cp = System.getProperty("java.class.path", "");
        for (String part : cp.split(File.pathSeparator)) {
            if (part.isBlank()) {
                continue;
            }
            have.add(absolutePath(part));
        }
        return have;
    }

    static String absoluteClassPath() {
        return String.join(File.pathSeparator, currentClasspath());
    }

    private static String absolutePath(String path) {
        return Path.of(path).toAbsolutePath().normalize().toString();
    }

    private static void fail(String message) {
        System.err.println("[swinginweb] " + message);
        System.exit(2);
    }
}
