package com.validator.spring25.vfs;

import com.validator.spring25.context.AntPathMatcher;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Supports either an exploded WAR directory or separate Gradle build directories
 * (--classes-dir, --resources-dir, --web-inf, --lib-dir).
 */
public final class DirectoryInputArchive implements InputArchive {

    private final String description;
    private final File webRootDir;      // parent of WEB-INF (or null if webInfDir provided directly)
    private final File webInfDir;
    private final List<File> classesDirs;
    private final List<File> resourcesDirs;
    private final List<File> libJars;
    private final AntPathMatcher matcher = new AntPathMatcher();
    private final Map<String, byte[]> lazyClassCache = new HashMap<String, byte[]>();

    public static DirectoryInputArchive fromExplodedWar(File explodedWarDir) {
        File webInf = new File(explodedWarDir, "WEB-INF");
        List<File> classes = new ArrayList<File>();
        File webInfClasses = new File(webInf, "classes");
        if (webInfClasses.isDirectory()) {
            classes.add(webInfClasses);
        }
        List<File> resources = new ArrayList<File>(classes);
        List<File> jars = collectJars(new File(webInf, "lib"));
        return new DirectoryInputArchive(explodedWarDir.getAbsolutePath(), explodedWarDir, webInf,
                classes, resources, jars);
    }

    public static DirectoryInputArchive fromSeparateDirs(List<File> classesDirs, List<File> resourcesDirs,
                                                         File webInfDir, List<File> libDirs) {
        List<File> dedupedClasses = deduplicateFiles(classesDirs);
        List<File> jars = new ArrayList<File>();
        if (libDirs != null) {
            for (File dir : libDirs) {
                if (dir.isFile() && dir.getName().endsWith(".jar")) {
                    jars.add(dir);
                } else if (dir.isDirectory()) {
                    jars.addAll(collectJars(dir));
                }
            }
        }
        if (webInfDir != null) {
            File webInfLib = new File(webInfDir, "lib");
            if (webInfLib.isDirectory()) {
                jars.addAll(collectJars(webInfLib));
            }
        }
        List<File> dedupedJars = deduplicateFiles(jars);

        List<File> mergedResources = new ArrayList<File>();
        if (resourcesDirs != null) {
            mergedResources.addAll(resourcesDirs);
        }
        mergedResources.addAll(dedupedClasses);
        List<File> dedupedResources = deduplicateFiles(mergedResources);

        File webRoot = (webInfDir != null) ? webInfDir.getParentFile() : null;
        String desc = "dirs[classes=" + dedupedClasses + ", webInf=" + webInfDir + "]";
        return new DirectoryInputArchive(desc, webRoot, webInfDir,
                dedupedClasses, dedupedResources, dedupedJars);
    }

    private static List<File> deduplicateFiles(List<File> files) {
        List<File> out = new ArrayList<File>();
        if (files == null) {
            return out;
        }
        List<String> seen = new ArrayList<String>();
        for (File f : files) {
            if (f == null) {
                continue;
            }
            String key;
            try {
                key = f.getCanonicalPath();
            } catch (IOException e) {
                key = f.getAbsolutePath();
            }
            if (!seen.contains(key)) {
                seen.add(key);
                out.add(f);
            }
        }
        return out;
    }

    private DirectoryInputArchive(String description, File webRootDir, File webInfDir,
                                  List<File> classesDirs, List<File> resourcesDirs, List<File> libJars) {
        this.description = description;
        this.webRootDir = webRootDir;
        this.webInfDir = webInfDir;
        this.classesDirs = classesDirs;
        this.resourcesDirs = resourcesDirs;
        this.libJars = libJars;
    }

    private static List<File> collectJars(File dir) {
        List<File> result = new ArrayList<File>();
        if (dir == null || !dir.isDirectory()) {
            return result;
        }
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().endsWith(".jar")) {
                    result.add(f);
                }
            }
        }
        return result;
    }

    @Override
    public String getDescription() {
        return description;
    }

    private File resolveWebFile(String relativeToWebRoot) {
        String norm = InputArchive.normalizeRelPath(relativeToWebRoot);
        if (webInfDir != null && norm.startsWith("WEB-INF/")) {
            return new File(webInfDir, norm.substring("WEB-INF/".length()));
        }
        if (webRootDir != null) {
            return new File(webRootDir, norm);
        }
        if (webInfDir != null) {
            return new File(webInfDir, norm);
        }
        return null;
    }

    @Override
    public boolean existsWebInf(String relativeToWebRoot) {
        File f = resolveWebFile(relativeToWebRoot);
        return f != null && f.isFile();
    }

    @Override
    public byte[] readWebInfResource(String relativeToWebRoot) throws IOException {
        File f = resolveWebFile(relativeToWebRoot);
        if (f == null || !f.isFile()) {
            return null;
        }
        return Files.readAllBytes(f.toPath());
    }

    @Override
    public List<ResourceEntry> findWebInfResources(String antPattern) throws IOException {
        String normPattern = InputArchive.normalizeRelPath(antPattern);
        List<ResourceEntry> result = new ArrayList<ResourceEntry>();
        if (!matcher.isPattern(normPattern)) {
            byte[] data = readWebInfResource(normPattern);
            if (data != null) {
                result.add(new ResourceEntry(normPattern, "WEB-INF", data));
            }
            return result;
        }
        File baseDir;
        String basePrefix;
        if (normPattern.startsWith("WEB-INF/") && webInfDir != null && webInfDir.isDirectory()) {
            baseDir = webInfDir;
            basePrefix = "WEB-INF/";
        } else if (webRootDir != null && webRootDir.isDirectory()) {
            baseDir = webRootDir;
            basePrefix = "";
        } else {
            return result;
        }

        Path rootPath = baseDir.toPath();
        try (Stream<Path> walk = Files.walk(rootPath)) {
            List<Path> files = new ArrayList<Path>();
            walk.filter(Files::isRegularFile).forEach(files::add);
            for (Path p : files) {
                String rel = basePrefix + InputArchive.normalizeRelPath(rootPath.relativize(p).toString());
                if (matcher.match(normPattern, rel)) {
                    result.add(new ResourceEntry(rel, "WEB-INF", Files.readAllBytes(p)));
                }
            }
        }
        return result;
    }

    @Override
    public List<ResourceEntry> findClasspathResources(String antPattern, boolean searchAllJars,
                                                      Predicate<String> jarNameFilter) throws IOException {
        String normPattern = InputArchive.normalizeRelPath(antPattern);
        List<ResourceEntry> result = new ArrayList<ResourceEntry>();
        List<String> seen = new ArrayList<String>();

        for (File dir : resourcesDirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            Path rootPath = dir.toPath();
            try (Stream<Path> walk = Files.walk(rootPath)) {
                List<Path> files = new ArrayList<Path>();
                walk.filter(Files::isRegularFile).forEach(files::add);
                for (Path p : files) {
                    String rel = InputArchive.normalizeRelPath(rootPath.relativize(p).toString());
                    if (matchesResource(normPattern, rel)) {
                        String dedupeKey = dir.getAbsolutePath() + "::" + rel;
                        if (!seen.contains(dedupeKey)) {
                            seen.add(dedupeKey);
                            result.add(new ResourceEntry("classpath:" + rel, dir.getName(), Files.readAllBytes(p)));
                            if (!searchAllJars && !matcher.isPattern(normPattern)) {
                                return result;
                            }
                        }
                    }
                }
            }
        }

        if (searchAllJars || result.isEmpty()) {
            for (File jar : libJars) {
                if (jarNameFilter != null && !jarNameFilter.test(jar.getName())) {
                    continue;
                }
                try (JarFile jf = new JarFile(jar)) {
                    Enumeration<JarEntry> entries = jf.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry je = entries.nextElement();
                        if (je.isDirectory()) {
                            continue;
                        }
                        String innerName = InputArchive.normalizeRelPath(je.getName());
                        if (matchesResource(normPattern, innerName)) {
                            try (InputStream in = jf.getInputStream(je)) {
                                result.add(new ResourceEntry("classpath:" + innerName,
                                        "WEB-INF/lib/" + jar.getName(), InputArchive.readAllBytes(in)));
                            }
                            if (!searchAllJars && !matcher.isPattern(normPattern)) {
                                return result;
                            }
                        }
                    }
                }
            }
        }
        return result;
    }

    private boolean matchesResource(String normPattern, String candidate) {
        if (!matcher.isPattern(normPattern)) {
            return normPattern.equals(candidate);
        }
        return matcher.match(normPattern, candidate);
    }

    @Override
    public void scanClasses(Predicate<String> classesDirFilter,
                            Predicate<String> libJarClassFilter,
                            boolean includeLibJars,
                            Predicate<String> jarNameFilter,
                            ClassEntryConsumer consumer) throws IOException {
        for (File dir : classesDirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            Path rootPath = dir.toPath();
            String sourceLabel = (webInfDir != null && dir.equals(new File(webInfDir, "classes")))
                    ? "WEB-INF/classes"
                    : dir.getPath();
            try (Stream<Path> walk = Files.walk(rootPath)) {
                List<Path> files = new ArrayList<Path>();
                walk.filter(Files::isRegularFile).forEach(files::add);
                for (Path p : files) {
                    String rel = InputArchive.normalizeRelPath(rootPath.relativize(p).toString());
                    if (!rel.endsWith(".class")) {
                        continue;
                    }
                    String internalName = rel.substring(0, rel.length() - 6);
                    if (classesDirFilter == null || classesDirFilter.test(internalName)) {
                        consumer.accept(sourceLabel, rel, Files.readAllBytes(p));
                    }
                }
            }
        }

        if (!includeLibJars) {
            return;
        }
        for (File jar : libJars) {
            if (jarNameFilter != null && !jarNameFilter.test(jar.getName())) {
                continue;
            }
            try (JarFile jf = new JarFile(jar)) {
                Enumeration<JarEntry> entries = jf.entries();
                while (entries.hasMoreElements()) {
                    JarEntry je = entries.nextElement();
                    if (je.isDirectory()) {
                        continue;
                    }
                    String innerName = InputArchive.normalizeRelPath(je.getName());
                    if (!innerName.endsWith(".class") || innerName.startsWith("META-INF/")
                            || innerName.equals("module-info.class") || innerName.endsWith("/module-info.class")) {
                        continue;
                    }
                    String internalName = innerName.substring(0, innerName.length() - 6);
                    if (libJarClassFilter == null || libJarClassFilter.test(internalName)) {
                        try (InputStream in = jf.getInputStream(je)) {
                            consumer.accept("WEB-INF/lib/" + jar.getName(), innerName, InputArchive.readAllBytes(in));
                        }
                    }
                }
            } catch (IOException ignored) {
                // Skip unreadable JAR
            }
        }
    }

    @Override
    public byte[] findClassBytes(String internalClassName) throws IOException {
        if (lazyClassCache.containsKey(internalClassName)) {
            return lazyClassCache.get(internalClassName);
        }
        String rel = internalClassName + ".class";
        for (File dir : classesDirs) {
            File f = new File(dir, rel);
            if (f.isFile()) {
                try (InputStream in = new FileInputStream(f)) {
                    byte[] bytes = InputArchive.readAllBytes(in);
                    lazyClassCache.put(internalClassName, bytes);
                    return bytes;
                }
            }
        }
        for (File jar : libJars) {
            try (JarFile jf = new JarFile(jar)) {
                JarEntry je = jf.getJarEntry(rel);
                if (je != null && !je.isDirectory()) {
                    try (InputStream in = jf.getInputStream(je)) {
                        byte[] bytes = InputArchive.readAllBytes(in);
                        lazyClassCache.put(internalClassName, bytes);
                        return bytes;
                    }
                }
            }
        }
        lazyClassCache.put(internalClassName, null);
        return null;
    }

    @Override
    public void close() {
        // Nothing to close for filesystem-backed archive
    }
}
