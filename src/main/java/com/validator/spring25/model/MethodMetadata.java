package com.validator.spring25.model;

import org.objectweb.asm.Opcodes;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

public final class MethodMetadata {
    private final String name;
    private final String descriptor;
    private final int access;
    private final int firstLineNumber;
    private final Map<String, AnnotationData> annotations;

    public MethodMetadata(String name, String descriptor, int access, int firstLineNumber,
                          Map<String, AnnotationData> annotations) {
        this.name = name;
        this.descriptor = descriptor;
        this.access = access;
        this.firstLineNumber = firstLineNumber;
        this.annotations = Collections.unmodifiableMap(new LinkedHashMap<String, AnnotationData>(annotations));
    }

    public String getName() {
        return name;
    }

    public String getDescriptor() {
        return descriptor;
    }

    public String getSignatureKey() {
        return name + descriptor;
    }

    /**
     * Java override-compatible key: method name + parameter types only (ignoring return type)
     * so covariant return-type overrides are recognized as overriding the superclass method.
     */
    public String getOverrideKey() {
        int closeParen = descriptor.indexOf(')');
        if (closeParen >= 0) {
            return name + descriptor.substring(0, closeParen + 1);
        }
        return name + descriptor;
    }

    public int getAccess() {
        return access;
    }

    public int getFirstLineNumber() {
        return firstLineNumber;
    }

    public Map<String, AnnotationData> getAnnotations() {
        return annotations;
    }

    public AnnotationData getAnnotation(String fqcn) {
        return annotations.get(fqcn);
    }

    public boolean isPublic() {
        return (access & Opcodes.ACC_PUBLIC) != 0;
    }

    public boolean isPrivate() {
        return (access & Opcodes.ACC_PRIVATE) != 0;
    }

    public boolean isStatic() {
        return (access & Opcodes.ACC_STATIC) != 0;
    }

    public boolean isAbstract() {
        return (access & Opcodes.ACC_ABSTRACT) != 0;
    }

    public boolean isBridge() {
        return (access & Opcodes.ACC_BRIDGE) != 0;
    }

    public boolean isSynthetic() {
        return (access & Opcodes.ACC_SYNTHETIC) != 0;
    }

    public boolean isConstructorOrInitializer() {
        return "<init>".equals(name) || "<clinit>".equals(name);
    }
}
