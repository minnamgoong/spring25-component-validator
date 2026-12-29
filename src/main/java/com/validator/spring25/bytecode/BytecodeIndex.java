package com.validator.spring25.bytecode;

import com.validator.spring25.context.AntPathMatcher;
import com.validator.spring25.model.AnnotationData;
import com.validator.spring25.model.ClassMetadata;
import com.validator.spring25.vfs.InputArchive;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Indexes scanned classes matching target base packages and provides lazy on-demand
 * resolution for superclasses, interfaces, and meta-annotations.
 */
public final class BytecodeIndex {

    public static final String SPRING_COMPONENT = "org.springframework.stereotype.Component";
    public static final String SPRING_CONTROLLER = "org.springframework.stereotype.Controller";
    public static final String SPRING_SERVICE = "org.springframework.stereotype.Service";
    public static final String SPRING_REPOSITORY = "org.springframework.stereotype.Repository";
    public static final String SPRING_REQUEST_MAPPING = "org.springframework.web.bind.annotation.RequestMapping";

    private static final Set<String> BUILTIN_COMPONENT_META = new HashSet<String>();
    static {
        BUILTIN_COMPONENT_META.add(SPRING_COMPONENT);
        BUILTIN_COMPONENT_META.add(SPRING_CONTROLLER);
        BUILTIN_COMPONENT_META.add(SPRING_SERVICE);
        BUILTIN_COMPONENT_META.add(SPRING_REPOSITORY);
    }

    private final InputArchive archive;
    private final AsmClassParser parser = new AsmClassParser();
    private final Map<String, ClassMetadata> scannedClasses = new LinkedHashMap<String, ClassMetadata>();
    private final Map<String, ClassMetadata> lazyCache = new HashMap<String, ClassMetadata>();
    private final Map<String, List<ClassMetadata>> duplicateClassLocations = new LinkedHashMap<String, List<ClassMetadata>>();

    public BytecodeIndex(InputArchive archive) {
        this.archive = archive;
    }

    public void indexPackages(Collection<String> classesDirPackages,
                              Collection<String> libJarPackages,
                              boolean includeLibJars,
                              Predicate<String> jarNameFilter) throws IOException {
        Predicate<String> classesFilter = buildPackageFilter(classesDirPackages);
        Predicate<String> libFilter = buildPackageFilter(libJarPackages);

        archive.scanClasses(classesFilter, libFilter, includeLibJars, jarNameFilter,
                new InputArchive.ClassEntryConsumer() {
                    @Override
                    public void accept(String archiveSource, String entryPath, byte[] classBytes) {
                        ClassMetadata meta = parser.parse(classBytes, archiveSource, entryPath);
                        String fqcn = meta.getClassName();
                        if (scannedClasses.containsKey(fqcn)) {
                            List<ClassMetadata> dups = duplicateClassLocations.get(fqcn);
                            if (dups == null) {
                                dups = new ArrayList<ClassMetadata>();
                                dups.add(scannedClasses.get(fqcn));
                                duplicateClassLocations.put(fqcn, dups);
                            }
                            dups.add(meta);
                        } else {
                            scannedClasses.put(fqcn, meta);
                        }
                    }
                });
    }

    private static Predicate<String> buildPackageFilter(Collection<String> basePackages) {
        final List<String> exactPrefixes = new ArrayList<String>();
        final List<String> wildcardPatterns = new ArrayList<String>();
        final AntPathMatcher matcher = new AntPathMatcher("/");
        boolean scanAll = false;
        if (basePackages == null || basePackages.isEmpty()) {
            scanAll = true;
        } else {
            for (String pkg : basePackages) {
                if (pkg == null) {
                    continue;
                }
                String trimmed = pkg.trim();
                if (trimmed.isEmpty() || "*".equals(trimmed) || "**".equals(trimmed)) {
                    scanAll = true;
                    break;
                }
                String pathForm = trimmed.replace('.', '/');
                while (pathForm.endsWith("/")) {
                    pathForm = pathForm.substring(0, pathForm.length() - 1);
                }
                if (matcher.isPattern(pathForm)) {
                    // Spring converts base-package "com.app.*.web" into resource pattern "com/app/*/web/**"
                    wildcardPatterns.add(pathForm + "/**");
                } else {
                    exactPrefixes.add(pathForm + "/");
                }
            }
        }
        final boolean finalScanAll = scanAll;
        return new Predicate<String>() {
            @Override
            public boolean test(String internalName) {
                if (internalName.startsWith("META-INF/")
                        || "module-info".equals(internalName)
                        || internalName.endsWith("/module-info")) {
                    return false;
                }
                if (finalScanAll) {
                    return true;
                }
                for (String prefix : exactPrefixes) {
                    if (internalName.startsWith(prefix)) {
                        return true;
                    }
                }
                for (String pattern : wildcardPatterns) {
                    if (matcher.match(pattern, internalName)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }

    public Collection<ClassMetadata> getScannedClasses() {
        return Collections.unmodifiableCollection(scannedClasses.values());
    }

    public Map<String, List<ClassMetadata>> getDuplicateClassLocations() {
        return Collections.unmodifiableMap(duplicateClassLocations);
    }

    public ClassMetadata getClassMetadata(String fqcn) {
        if (fqcn == null || fqcn.startsWith("java.") || fqcn.startsWith("javax.") || fqcn.startsWith("sun.")) {
            return null;
        }
        ClassMetadata found = scannedClasses.get(fqcn);
        if (found != null) {
            return found;
        }
        if (lazyCache.containsKey(fqcn)) {
            return lazyCache.get(fqcn);
        }
        try {
            String internal = fqcn.replace('.', '/');
            byte[] bytes = archive.findClassBytes(internal);
            if (bytes != null) {
                ClassMetadata parsed = parser.parse(bytes, "classpath", internal + ".class");
                lazyCache.put(fqcn, parsed);
                return parsed;
            }
        } catch (IOException ignored) {
            // Class not present in archive (e.g., JDK or container-provided API)
        }
        lazyCache.put(fqcn, null);
        return null;
    }

    /**
     * Checks whether a class has targetAnnotationFqcn directly or via meta-annotations.
     * Knows Spring 2.5 built-in stereotypes even if spring.jar is not packaged in the archive.
     */
    public boolean hasAnnotationOrMeta(ClassMetadata cls, String targetAnnotationFqcn) {
        if (cls == null || targetAnnotationFqcn == null) {
            return false;
        }
        Set<String> visited = new HashSet<String>();
        for (String annFqcn : cls.getAnnotations().keySet()) {
            if (matchesAnnotationOrMeta(annFqcn, targetAnnotationFqcn, visited)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesAnnotationOrMeta(String currentAnnFqcn, String targetAnnFqcn, Set<String> visited) {
        if (targetAnnFqcn.equals(currentAnnFqcn)) {
            return true;
        }
        // Built-in Spring 2.5 knowledge when spring.jar isn't scanned
        if (SPRING_COMPONENT.equals(targetAnnFqcn) && BUILTIN_COMPONENT_META.contains(currentAnnFqcn)) {
            return true;
        }
        if (!visited.add(currentAnnFqcn)) {
            return false;
        }
        if (currentAnnFqcn.startsWith("java.lang.annotation.")) {
            return false;
        }
        ClassMetadata annClass = getClassMetadata(currentAnnFqcn);
        if (annClass == null) {
            return false;
        }
        for (String metaAnn : annClass.getAnnotations().keySet()) {
            if (matchesAnnotationOrMeta(metaAnn, targetAnnFqcn, visited)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Finds annotation on class or inherited from superclasses/interfaces (Spring AnnotationUtils.findAnnotation).
     */
    public AnnotationData findAnnotationOnTypeHierarchy(ClassMetadata cls, String targetAnnotationFqcn) {
        return findAnnotationOnTypeHierarchy(cls, targetAnnotationFqcn, new HashSet<String>());
    }

    private AnnotationData findAnnotationOnTypeHierarchy(ClassMetadata cls, String targetAnnotationFqcn,
                                                         Set<String> visited) {
        if (cls == null || !visited.add(cls.getClassName())) {
            return null;
        }
        AnnotationData direct = cls.getAnnotation(targetAnnotationFqcn);
        if (direct != null) {
            return direct;
        }
        for (String iface : cls.getInterfaces()) {
            ClassMetadata ifaceMeta = getClassMetadata(iface);
            AnnotationData found = findAnnotationOnTypeHierarchy(ifaceMeta, targetAnnotationFqcn, visited);
            if (found != null) {
                return found;
            }
        }
        if (cls.getSuperName() != null) {
            ClassMetadata superMeta = getClassMetadata(cls.getSuperName());
            return findAnnotationOnTypeHierarchy(superMeta, targetAnnotationFqcn, visited);
        }
        return null;
    }

    /**
     * Checks if cls is assignable to targetTypeFqcn (same class, superclass, or implemented interface).
     */
    public boolean isAssignableTo(ClassMetadata cls, String targetTypeFqcn) {
        return isAssignableTo(cls, targetTypeFqcn, new HashSet<String>());
    }

    private boolean isAssignableTo(ClassMetadata cls, String targetTypeFqcn, Set<String> visited) {
        if (cls == null || targetTypeFqcn == null) {
            return false;
        }
        if (targetTypeFqcn.equals(cls.getClassName())) {
            return true;
        }
        if (!visited.add(cls.getClassName())) {
            return false;
        }
        for (String iface : cls.getInterfaces()) {
            if (targetTypeFqcn.equals(iface)) {
                return true;
            }
            ClassMetadata ifaceMeta = getClassMetadata(iface);
            if (isAssignableTo(ifaceMeta, targetTypeFqcn, visited)) {
                return true;
            }
        }
        if (cls.getSuperName() != null) {
            if (targetTypeFqcn.equals(cls.getSuperName())) {
                return true;
            }
            ClassMetadata superMeta = getClassMetadata(cls.getSuperName());
            return isAssignableTo(superMeta, targetTypeFqcn, visited);
        }
        return false;
    }

    /**
     * Returns all classes in superclass chain starting from concrete class down to (excluding) Object.
     */
    public List<ClassMetadata> getSuperclassChain(ClassMetadata concrete) {
        List<ClassMetadata> chain = new ArrayList<ClassMetadata>();
        Set<String> visited = new HashSet<String>();
        ClassMetadata curr = concrete;
        while (curr != null && visited.add(curr.getClassName())) {
            chain.add(curr);
            if (curr.getSuperName() == null || "java.lang.Object".equals(curr.getSuperName())) {
                break;
            }
            curr = getClassMetadata(curr.getSuperName());
        }
        return chain;
    }

    public boolean isControllerClass(ClassMetadata cls, Collection<String> controllerAnnotations) {
        if (cls == null) {
            return false;
        }
        for (String ann : controllerAnnotations) {
            if (hasAnnotationOrMeta(cls, ann)) {
                return true;
            }
        }
        return false;
    }
}
