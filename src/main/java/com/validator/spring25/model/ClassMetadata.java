package com.validator.spring25.model;

import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ClassMetadata {
    private final String className;       // FQCN: com.app.UserController
    private final String internalName;    // com/app/UserController
    private final String superName;       // FQCN or null (for java.lang.Object)
    private final List<String> interfaces;
    private final int access;
    private final boolean nonStaticInnerClass;
    private final String sourceFile;
    private final String archiveSource;
    private final String entryPath;
    private final Map<String, AnnotationData> annotations;
    private final List<MethodMetadata> methods;
    private final Map<String, Object> annotationDefaults;

    public ClassMetadata(String className, String internalName, String superName, List<String> interfaces,
                         int access, boolean nonStaticInnerClass, String sourceFile,
                         String archiveSource, String entryPath,
                         Map<String, AnnotationData> annotations, List<MethodMetadata> methods,
                         Map<String, Object> annotationDefaults) {
        this.className = className;
        this.internalName = internalName;
        this.superName = superName;
        this.interfaces = Collections.unmodifiableList(new ArrayList<String>(interfaces));
        this.access = access;
        this.nonStaticInnerClass = nonStaticInnerClass;
        this.sourceFile = sourceFile;
        this.archiveSource = archiveSource;
        this.entryPath = entryPath;
        this.annotations = Collections.unmodifiableMap(new LinkedHashMap<String, AnnotationData>(annotations));
        this.methods = Collections.unmodifiableList(new ArrayList<MethodMetadata>(methods));
        this.annotationDefaults = Collections.unmodifiableMap(new LinkedHashMap<String, Object>(annotationDefaults));
    }

    public String getClassName() {
        return className;
    }

    public String getInternalName() {
        return internalName;
    }

    public String getSuperName() {
        return superName;
    }

    public List<String> getInterfaces() {
        return interfaces;
    }

    public int getAccess() {
        return access;
    }

    public boolean isInterface() {
        return (access & Opcodes.ACC_INTERFACE) != 0;
    }

    public boolean isAbstract() {
        return (access & Opcodes.ACC_ABSTRACT) != 0;
    }

    public boolean isAnnotation() {
        return (access & Opcodes.ACC_ANNOTATION) != 0;
    }

    public boolean isEnum() {
        return (access & Opcodes.ACC_ENUM) != 0;
    }

    public boolean isSynthetic() {
        return (access & Opcodes.ACC_SYNTHETIC) != 0;
    }

    public boolean isNonStaticInnerClass() {
        return nonStaticInnerClass;
    }

    public boolean isModule() {
        return (access & Opcodes.ACC_MODULE) != 0;
    }

    /**
     * Mirrors Spring's ClassPathScanningCandidateComponentProvider.isCandidateComponent(AnnotatedBeanDefinition):
     * concrete (not interface/abstract/annotation/module) and independent (top-level or static nested).
     */
    public boolean isConcreteCandidate() {
        return !isInterface() && !isAbstract() && !isAnnotation() && !isModule()
                && !isSynthetic() && !nonStaticInnerClass;
    }

    public String getSourceFile() {
        return sourceFile;
    }

    public String getArchiveSource() {
        return archiveSource;
    }

    public String getEntryPath() {
        return entryPath;
    }

    public Map<String, AnnotationData> getAnnotations() {
        return annotations;
    }

    public AnnotationData getAnnotation(String fqcn) {
        return annotations.get(fqcn);
    }

    public List<MethodMetadata> getMethods() {
        return methods;
    }

    public Map<String, Object> getAnnotationDefaults() {
        return annotationDefaults;
    }

    public SourceLocation toLocation() {
        return SourceLocation.forClass(className, sourceFile, archiveSource);
    }
}
