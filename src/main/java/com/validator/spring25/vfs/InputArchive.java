package com.validator.spring25.vfs;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.function.Predicate;

/**
 * Virtual File System abstraction over a packaged .war, exploded WAR directory,
 * or separate Gradle build directories (classes + WEB-INF + lib).
 */
public interface InputArchive extends Closeable {

    interface ClassEntryConsumer {
        void accept(String archiveSource, String entryPath, byte[] classBytes);
    }

    final class ResourceEntry {
        private final String logicalPath;   // e.g. WEB-INF/dispatcher-servlet.xml or classpath:spring/ctx.xml
        private final String archiveSource; // e.g. WEB-INF/classes or WEB-INF/lib/common.jar
        private final byte[] content;

        public ResourceEntry(String logicalPath, String archiveSource, byte[] content) {
            this.logicalPath = logicalPath;
            this.archiveSource = archiveSource;
            this.content = content;
        }

        public String getLogicalPath() {
            return logicalPath;
        }

        public String getArchiveSource() {
            return archiveSource;
        }

        public byte[] getContent() {
            return content;
        }
    }

    String getDescription();

    boolean existsWebInf(String relativeToWebRoot);

    byte[] readWebInfResource(String relativeToWebRoot) throws IOException;

    List<ResourceEntry> findWebInfResources(String antPattern) throws IOException;

    List<ResourceEntry> findClasspathResources(String antPattern, boolean searchAllJars,
                                               Predicate<String> jarNameFilter) throws IOException;

    void scanClasses(Predicate<String> classesDirFilter,
                     Predicate<String> libJarClassFilter,
                     boolean includeLibJars,
                     Predicate<String> jarNameFilter,
                     ClassEntryConsumer consumer) throws IOException;

    byte[] findClassBytes(String internalClassName) throws IOException;

    static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static String normalizeRelPath(String path) {
        if (path == null) {
            return "";
        }
        String norm = path.replace('\\', '/');
        while (norm.startsWith("/")) {
            norm = norm.substring(1);
        }
        return norm;
    }
}
