package com.validator.spring25.bytecode;

import com.validator.spring25.model.AnnotationData;
import com.validator.spring25.model.ClassMetadata;
import com.validator.spring25.model.MethodMetadata;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Zero-classloading ASM 9 bytecode parser that extracts class hierarchy,
 * annotations (with nested arrays/enums/annotations), annotation defaults,
 * SourceFile, and method first line numbers from JDK 1.1..23 bytecode.
 */
public final class AsmClassParser {

    public ClassMetadata parse(byte[] classBytes, String archiveSource, String entryPath) {
        ClassReader reader = new ClassReader(classBytes);
        MetadataCollector collector = new MetadataCollector(archiveSource, entryPath);
        reader.accept(collector, ClassReader.SKIP_FRAMES);
        return collector.build();
    }

    static String descriptorToClassName(String descriptor) {
        return Type.getType(descriptor).getClassName();
    }

    static String internalToClassName(String internalName) {
        return internalName == null ? null : internalName.replace('/', '.');
    }

    private static final class MetadataCollector extends ClassVisitor {
        private final String archiveSource;
        private final String entryPath;

        private String internalName;
        private String className;
        private String superName;
        private final List<String> interfaces = new ArrayList<String>();
        private int access;
        private boolean nonStaticInnerClass;
        private String sourceFile;
        private final Map<String, AnnotationData> classAnnotations = new LinkedHashMap<String, AnnotationData>();
        private final List<MethodMetadata> methods = new ArrayList<MethodMetadata>();
        private final Map<String, Object> annotationDefaults = new LinkedHashMap<String, Object>();

        MetadataCollector(String archiveSource, String entryPath) {
            super(Opcodes.ASM9);
            this.archiveSource = archiveSource;
            this.entryPath = entryPath;
        }

        @Override
        public void visit(int version, int access, String name, String signature,
                          String superName, String[] interfaces) {
            this.access = access;
            this.internalName = name;
            this.className = internalToClassName(name);
            this.superName = internalToClassName(superName);
            if (interfaces != null) {
                for (String iface : interfaces) {
                    this.interfaces.add(internalToClassName(iface));
                }
            }
        }

        @Override
        public void visitSource(String source, String debug) {
            this.sourceFile = source;
        }

        @Override
        public void visitInnerClass(String name, String outerName, String innerName, int access) {
            if (name != null && name.equals(this.internalName)) {
                // Local/anonymous classes have outerName == null or innerName == null;
                // non-static member inner classes have outerName != null and lack ACC_STATIC
                if (outerName == null || innerName == null || (access & Opcodes.ACC_STATIC) == 0) {
                    this.nonStaticInnerClass = true;
                }
            }
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            final String annClassName = descriptorToClassName(descriptor);
            final Map<String, Object> attrs = new LinkedHashMap<String, Object>();
            return new MapAnnotationVisitor(attrs, new Runnable() {
                @Override
                public void run() {
                    classAnnotations.put(annClassName, new AnnotationData(annClassName, attrs));
                }
            });
        }

        @Override
        public MethodVisitor visitMethod(final int access, final String name, final String descriptor,
                                         String signature, String[] exceptions) {
            final Map<String, AnnotationData> methodAnnotations = new LinkedHashMap<String, AnnotationData>();
            final int[] minLine = new int[] { -1 };
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String annDesc, boolean visible) {
                    final String annClassName = descriptorToClassName(annDesc);
                    final Map<String, Object> attrs = new LinkedHashMap<String, Object>();
                    return new MapAnnotationVisitor(attrs, new Runnable() {
                        @Override
                        public void run() {
                            methodAnnotations.put(annClassName, new AnnotationData(annClassName, attrs));
                        }
                    });
                }

                @Override
                public AnnotationVisitor visitAnnotationDefault() {
                    return new SingleValueAnnotationVisitor(new ValueReceiver() {
                        @Override
                        public void receive(Object value) {
                            annotationDefaults.put(name, value);
                        }
                    });
                }

                @Override
                public void visitLineNumber(int line, Label start) {
                    if (minLine[0] == -1 || line < minLine[0]) {
                        minLine[0] = line;
                    }
                }

                @Override
                public void visitEnd() {
                    methods.add(new MethodMetadata(name, descriptor, access, minLine[0], methodAnnotations));
                }
            };
        }

        ClassMetadata build() {
            return new ClassMetadata(
                    className, internalName, superName, interfaces, access,
                    nonStaticInnerClass, sourceFile, archiveSource, entryPath,
                    classAnnotations, methods, annotationDefaults);
        }
    }

    private interface ValueReceiver {
        void receive(Object value);
    }

    private static Object normalizeAsmValue(Object value) {
        if (value instanceof Type) {
            return ((Type) value).getClassName();
        }
        return value;
    }

    private static final class MapAnnotationVisitor extends AnnotationVisitor {
        private final Map<String, Object> target;
        private final Runnable onEnd;

        MapAnnotationVisitor(Map<String, Object> target, Runnable onEnd) {
            super(Opcodes.ASM9);
            this.target = target;
            this.onEnd = onEnd;
        }

        @Override
        public void visit(String name, Object value) {
            target.put(name, normalizeAsmValue(value));
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            target.put(name, new AnnotationData.EnumValue(descriptorToClassName(descriptor), value));
        }

        @Override
        public AnnotationVisitor visitAnnotation(final String name, String descriptor) {
            final String nestedClass = descriptorToClassName(descriptor);
            final Map<String, Object> nestedAttrs = new LinkedHashMap<String, Object>();
            return new MapAnnotationVisitor(nestedAttrs, new Runnable() {
                @Override
                public void run() {
                    target.put(name, new AnnotationData(nestedClass, nestedAttrs));
                }
            });
        }

        @Override
        public AnnotationVisitor visitArray(final String name) {
            final List<Object> items = new ArrayList<Object>();
            return new ArrayAnnotationVisitor(items, new Runnable() {
                @Override
                public void run() {
                    target.put(name, items);
                }
            });
        }

        @Override
        public void visitEnd() {
            if (onEnd != null) {
                onEnd.run();
            }
        }
    }

    private static final class ArrayAnnotationVisitor extends AnnotationVisitor {
        private final List<Object> items;
        private final Runnable onEnd;

        ArrayAnnotationVisitor(List<Object> items, Runnable onEnd) {
            super(Opcodes.ASM9);
            this.items = items;
            this.onEnd = onEnd;
        }

        @Override
        public void visit(String name, Object value) {
            items.add(normalizeAsmValue(value));
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            items.add(new AnnotationData.EnumValue(descriptorToClassName(descriptor), value));
        }

        @Override
        public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            final String nestedClass = descriptorToClassName(descriptor);
            final Map<String, Object> nestedAttrs = new LinkedHashMap<String, Object>();
            return new MapAnnotationVisitor(nestedAttrs, new Runnable() {
                @Override
                public void run() {
                    items.add(new AnnotationData(nestedClass, nestedAttrs));
                }
            });
        }

        @Override
        public void visitEnd() {
            if (onEnd != null) {
                onEnd.run();
            }
        }
    }

    private static final class SingleValueAnnotationVisitor extends AnnotationVisitor {
        private final ValueReceiver receiver;

        SingleValueAnnotationVisitor(ValueReceiver receiver) {
            super(Opcodes.ASM9);
            this.receiver = receiver;
        }

        @Override
        public void visit(String name, Object value) {
            receiver.receive(normalizeAsmValue(value));
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            receiver.receive(new AnnotationData.EnumValue(descriptorToClassName(descriptor), value));
        }

        @Override
        public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            final String nestedClass = descriptorToClassName(descriptor);
            final Map<String, Object> nestedAttrs = new LinkedHashMap<String, Object>();
            return new MapAnnotationVisitor(nestedAttrs, new Runnable() {
                @Override
                public void run() {
                    receiver.receive(new AnnotationData(nestedClass, nestedAttrs));
                }
            });
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            final List<Object> items = new ArrayList<Object>();
            return new ArrayAnnotationVisitor(items, new Runnable() {
                @Override
                public void run() {
                    receiver.receive(items);
                }
            });
        }
    }
}
