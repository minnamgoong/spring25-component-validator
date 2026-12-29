package com.validator.spring25.vfs;

import com.validator.spring25.context.AntPathMatcher;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads a packaged .war archive directly via ZipFile without unpacking to disk.
 * Nested WEB-INF/lib/*.jar files are streamed in-memory on demand.
 */
public final class WarInputArchive implements InputArchive {

    private static final String CLASSES_PREFIX = "WEB-INF/classes/";
    private static final String LIB_PREFIX = "WEB-INF/lib/";

    private final File warFile;
    private final ZipFile zipFile;
    private final AntPathMatcher matcher = new AntPathMatcher();
    private final List<String> allEntries = new ArrayList<String>();
    private final List<String> libJarEntries = new ArrayList<String>();
    private final Map<String, ZipEntry> entryMap = new LinkedHashMap<String, ZipEntry>();
    private final Map<String, byte[]> lazyClassCache = new HashMap<String, byte[]>();
    private Map<String, String> libClassToJarIndex = null;

    public WarInputArchive(File warFile) throws IOException {
        this.warFile = warFile;
        this.zipFile = new ZipFile(warFile);
        Enumeration<? extends ZipEntry> entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory()) {
                continue;
            }
            String name = InputArchive.normalizeRelPath(entry.getName());
            allEntries.add(name);
            entryMap.put(name, entry);
            if (name.startsWith(LIB_PREFIX) && name.endsWith(".jar")) {
                libJarEntries.add(name);
            }
        }
    }

    @Override
    public String getDescription() {
        return warFile.getAbsolutePath();
    }

    @Override
    public boolean existsWebInf(String relativeToWebRoot) {
        return entryMap.containsKey(InputArchive.normalizeRelPath(relativeToWebRoot));
    }

    @Override
    public byte[] readWebInfResource(String relativeToWebRoot) throws IOException {
        String key = InputArchive.normalizeRelPath(relativeToWebRoot);
        ZipEntry entry = entryMap.get(key);
        if (entry == null) {
            return null;
        }
        try (InputStream in = zipFile.getInputStream(entry)) {
            return InputArchive.readAllBytes(in);
        }
    }

    @Override
    public List<ResourceEntry> findWebInfResources(String antPattern) throws IOException {
        String normPattern = InputArchive.normalizeRelPath(antPattern);
        List<ResourceEntry> result = new ArrayList<ResourceEntry>();
        if (!matcher.isPattern(normPattern)) {
            byte[] data = readWebInfResource(normPattern);
            if (data != null) {
                result.add(new ResourceEntry(normPattern, "WAR", data));
            }
            return result;
        }
        for (String name : allEntries) {
            if (matcher.match(normPattern, name)) {
                byte[] data = readWebInfResource(name);
                if (data != null) {
                    result.add(new ResourceEntry(name, "WAR", data));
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

        // 1. Search WEB-INF/classes/
        for (String name : allEntries) {
            if (!name.startsWith(CLASSES_PREFIX)) {
                continue;
            }
            String cpRel = name.substring(CLASSES_PREFIX.length());
            if (matchesResource(normPattern, cpRel)) {
                byte[] data = readWebInfResource(name);
                if (data != null) {
                    result.add(new ResourceEntry("classpath:" + cpRel, "WEB-INF/classes", data));
                    if (!searchAllJars && !matcher.isPattern(normPattern)) {
                        return result;
                    }
                }
            }
        }

        // 2. Search WEB-INF/lib/*.jar
        if (searchAllJars || result.isEmpty()) {
            for (String jarEntryName : libJarEntries) {
                String jarShortName = jarEntryName.substring(LIB_PREFIX.length());
                if (jarNameFilter != null && !jarNameFilter.test(jarShortName)) {
                    continue;
                }
                ZipEntry jarZipEntry = entryMap.get(jarEntryName);
                if (jarZipEntry == null) {
                    continue;
                }
                try (InputStream raw = zipFile.getInputStream(jarZipEntry);
                     JarInputStream jis = new JarInputStream(raw)) {
                    JarEntry je;
                    while ((je = jis.getNextJarEntry()) != null) {
                        if (je.isDirectory()) {
                            continue;
                        }
                        String innerName = InputArchive.normalizeRelPath(je.getName());
                        if (matchesResource(normPattern, innerName)) {
                            byte[] data = InputArchive.readAllBytes(jis);
                            result.add(new ResourceEntry("classpath:" + innerName, jarEntryName, data));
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
        // 1. WEB-INF/classes
        for (String name : allEntries) {
            if (!name.startsWith(CLASSES_PREFIX) || !name.endsWith(".class")) {
                continue;
            }
            String internalName = name.substring(CLASSES_PREFIX.length(), name.length() - 6);
            if (classesDirFilter == null || classesDirFilter.test(internalName)) {
                byte[] bytes = readWebInfResource(name);
                if (bytes != null) {
                    consumer.accept("WEB-INF/classes", name, bytes);
                }
            }
        }

        // 2. WEB-INF/lib/*.jar
        if (!includeLibJars) {
            return;
        }
        for (String jarEntryName : libJarEntries) {
            String jarShortName = jarEntryName.substring(LIB_PREFIX.length());
            if (jarNameFilter != null && !jarNameFilter.test(jarShortName)) {
                continue;
            }
            ZipEntry jarZipEntry = entryMap.get(jarEntryName);
            if (jarZipEntry == null) {
                continue;
            }
            try (InputStream raw = zipFile.getInputStream(jarZipEntry);
                 JarInputStream jis = new JarInputStream(raw)) {
                JarEntry je;
                while ((je = jis.getNextJarEntry()) != null) {
                    if (je.isDirectory()) {
                        continue;
                    }
                    String innerName = InputArchive.normalizeRelPath(je.getName());
                    if (!isScannableClassEntry(innerName)) {
                        continue;
                    }
                    String internalName = innerName.substring(0, innerName.length() - 6);
                    if (libJarClassFilter == null || libJarClassFilter.test(internalName)) {
                        byte[] bytes = InputArchive.readAllBytes(jis);
                        consumer.accept(jarEntryName, innerName, bytes);
                    }
                }
            } catch (IOException ignored) {
                // Skip malformed nested JAR without aborting entire WAR validation
            }
        }
    }

    private static boolean isScannableClassEntry(String entryName) {
        if (!entryName.endsWith(".class")) {
            return false;
        }
        if (entryName.startsWith("META-INF/")) {
            return false;
        }
        return !entryName.equals("module-info.class") && !entryName.endsWith("/module-info.class");
    }

    @Override
    public byte[] findClassBytes(String internalClassName) throws IOException {
        if (lazyClassCache.containsKey(internalClassName)) {
            return lazyClassCache.get(internalClassName);
        }
        String classEntry = CLASSES_PREFIX + internalClassName + ".class";
        if (entryMap.containsKey(classEntry)) {
            byte[] data = readWebInfResource(classEntry);
            lazyClassCache.put(internalClassName, data);
            return data;
        }
        // Build jar class index lazily only if a superclass / meta-annotation outside WEB-INF/classes is needed
        if (libClassToJarIndex == null) {
            buildLibClassIndex();
        }
        String jarEntryName = libClassToJarIndex.get(internalClassName);
        if (jarEntryName == null) {
            lazyClassCache.put(internalClassName, null);
            return null;
        }
        String targetInner = internalClassName + ".class";
        ZipEntry jarZipEntry = entryMap.get(jarEntryName);
        if (jarZipEntry != null) {
            try (InputStream raw = zipFile.getInputStream(jarZipEntry);
                 JarInputStream jis = new JarInputStream(raw)) {
                JarEntry je;
                while ((je = jis.getNextJarEntry()) != null) {
                    if (!je.isDirectory() && targetInner.equals(InputArchive.normalizeRelPath(je.getName()))) {
                        byte[] data = InputArchive.readAllBytes(jis);
                        lazyClassCache.put(internalClassName, data);
                        return data;
                    }
                }
            }
        }
        lazyClassCache.put(internalClassName, null);
        return null;
    }

    private void buildLibClassIndex() throws IOException {
        libClassToJarIndex = new HashMap<String, String>();
        for (String jarEntryName : libJarEntries) {
            ZipEntry jarZipEntry = entryMap.get(jarEntryName);
            if (jarZipEntry == null) {
                continue;
            }
            try (InputStream raw = zipFile.getInputStream(jarZipEntry);
                 JarInputStream jis = new JarInputStream(raw)) {
                JarEntry je;
                while ((je = jis.getNextJarEntry()) != null) {
                    if (je.isDirectory()) {
                        continue;
                    }
                    String innerName = InputArchive.normalizeRelPath(je.getName());
                    if (isScannableClassEntry(innerName)) {
                        String internalName = innerName.substring(0, innerName.length() - 6);
                        if (!libClassToJarIndex.containsKey(internalName)) {
                            libClassToJarIndex.put(internalName, jarEntryName);
                        }
                    }
                }
            } catch (IOException ignored) {
                // Skip unreadable nested JAR
            }
        }
    }

    public List<String> getLibJarEntries() {
        return Collections.unmodifiableList(libJarEntries);
    }

    @Override
    public void close() throws IOException {
        zipFile.close();
    }
}
