package com.validator.spring25;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Helper that synthesizes real JDK 7 (V1_7) bytecode classes, JARs, and WAR archives for testing.
 */
public final class TestWarBuilder {

    public static final String CTRL_DESC = "Lorg/springframework/stereotype/Controller;";
    public static final String SVC_DESC = "Lorg/springframework/stereotype/Service;";
    public static final String COMP_DESC = "Lorg/springframework/stereotype/Component;";
    public static final String RM_DESC = "Lorg/springframework/web/bind/annotation/RequestMapping;";
    public static final String RM_METHOD_DESC = "Lorg/springframework/web/bind/annotation/RequestMethod;";
    public static final String INIT_BINDER_DESC = "Lorg/springframework/web/bind/annotation/InitBinder;";

    private final Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();

    public TestWarBuilder addText(String path, String content) {
        entries.put(path, content.getBytes(StandardCharsets.UTF_8));
        return this;
    }

    public TestWarBuilder addClass(String internalName, byte[] classBytes) {
        entries.put("WEB-INF/classes/" + internalName + ".class", classBytes);
        return this;
    }

    public TestWarBuilder addJar(String jarName, Map<String, byte[]> jarEntries) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (JarOutputStream jos = new JarOutputStream(baos)) {
            for (Map.Entry<String, byte[]> e : jarEntries.entrySet()) {
                jos.putNextEntry(new JarEntry(e.getKey()));
                jos.write(e.getValue());
                jos.closeEntry();
            }
        }
        entries.put("WEB-INF/lib/" + jarName, baos.toByteArray());
        return this;
    }

    public TestWarBuilder addStandardWebXml() {
        return addText("WEB-INF/web.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<web-app>\n"
                + "  <context-param>\n"
                + "    <param-name>contextConfigLocation</param-name>\n"
                + "    <param-value>/WEB-INF/applicationContext.xml</param-value>\n"
                + "  </context-param>\n"
                + "  <listener>\n"
                + "    <listener-class>org.springframework.web.context.ContextLoaderListener</listener-class>\n"
                + "  </listener>\n"
                + "  <servlet>\n"
                + "    <servlet-name>api</servlet-name>\n"
                + "    <servlet-class>org.springframework.web.servlet.DispatcherServlet</servlet-class>\n"
                + "    <init-param>\n"
                + "      <param-name>contextConfigLocation</param-name>\n"
                + "      <param-value>/WEB-INF/api-servlet.xml</param-value>\n"
                + "    </init-param>\n"
                + "  </servlet>\n"
                + "  <servlet-mapping>\n"
                + "    <servlet-name>api</servlet-name>\n"
                + "    <url-pattern>/*</url-pattern>\n"
                + "  </servlet-mapping>\n"
                + "</web-app>\n");
    }

    public TestWarBuilder addCleanSpringXmls(String basePackage) {
        addText("WEB-INF/applicationContext.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<beans xmlns=\"http://www.springframework.org/schema/beans\"\n"
                + "       xmlns:context=\"http://www.springframework.org/schema/context\">\n"
                + "  <context:component-scan base-package=\"" + basePackage + "\">\n"
                + "    <context:exclude-filter type=\"annotation\" expression=\"org.springframework.stereotype.Controller\"/>\n"
                + "  </context:component-scan>\n"
                + "</beans>\n");
        addText("WEB-INF/api-servlet.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<beans xmlns=\"http://www.springframework.org/schema/beans\"\n"
                + "       xmlns:context=\"http://www.springframework.org/schema/context\">\n"
                + "  <context:component-scan base-package=\"" + basePackage + "\" use-default-filters=\"false\">\n"
                + "    <context:include-filter type=\"annotation\" expression=\"org.springframework.stereotype.Controller\"/>\n"
                + "  </context:component-scan>\n"
                + "</beans>\n");
        return this;
    }

    public File buildWar(File outFile) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(outFile))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return outFile;
    }

    public File buildExplodedDir(File rootDir) throws IOException {
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            File target = new File(rootDir, e.getKey());
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(e.getValue());
            }
        }
        return rootDir;
    }

    public static final class ClassSpec {
        private final ClassWriter cw = new ClassWriter(0);
        private final String internalName;

        public ClassSpec(String internalName, int access, String superInternalName, String sourceFile) {
            this.internalName = internalName;
            // Emit real JDK 7 bytecode (V1_7 = class version 51)
            cw.visit(Opcodes.V1_7, access, internalName, null,
                    superInternalName == null ? "java/lang/Object" : superInternalName, null);
            if (sourceFile != null) {
                cw.visitSource(sourceFile, null);
            }
            // Default constructor
            MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
            init.visitCode();
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitMethodInsn(Opcodes.INVOKESPECIAL,
                    superInternalName == null ? "java/lang/Object" : superInternalName,
                    "<init>", "()V", false);
            init.visitInsn(Opcodes.RETURN);
            init.visitMaxs(1, 1);
            init.visitEnd();
        }

        public static ClassSpec controller(String internalName) {
            String simple = internalName.substring(internalName.lastIndexOf('/') + 1);
            return new ClassSpec(internalName, Opcodes.ACC_PUBLIC, "java/lang/Object", simple + ".java")
                    .annotateController(null);
        }

        public ClassSpec annotateController(String explicitName) {
            AnnotationVisitor av = cw.visitAnnotation(CTRL_DESC, true);
            if (explicitName != null) {
                av.visit("value", explicitName);
            }
            av.visitEnd();
            return this;
        }

        public ClassSpec annotateService(String explicitName) {
            AnnotationVisitor av = cw.visitAnnotation(SVC_DESC, true);
            if (explicitName != null) {
                av.visit("value", explicitName);
            }
            av.visitEnd();
            return this;
        }

        public ClassSpec annotateComponent(String explicitName) {
            AnnotationVisitor av = cw.visitAnnotation(COMP_DESC, true);
            if (explicitName != null) {
                av.visit("value", explicitName);
            }
            av.visitEnd();
            return this;
        }

        public ClassSpec classRequestMapping(String[] paths, String[] httpMethods, String[] params) {
            writeRequestMapping(cw.visitAnnotation(RM_DESC, true), paths, httpMethods, params);
            return this;
        }

        public ClassSpec addHandlerMethod(String name, String desc, int lineNumber,
                                          String[] paths, String[] httpMethods, String[] params) {
            return addHandlerMethodWithAccess(Opcodes.ACC_PUBLIC, name, desc, lineNumber, paths, httpMethods, params);
        }

        public ClassSpec addHandlerMethodWithAccess(int access, String name, String desc, int lineNumber,
                                                    String[] paths, String[] httpMethods, String[] params) {
            MethodVisitor mv = cw.visitMethod(access, name, desc, null, null);
            writeRequestMapping(mv.visitAnnotation(RM_DESC, true), paths, httpMethods, params);
            mv.visitCode();
            if (lineNumber > 0) {
                Label l = new Label();
                mv.visitLabel(l);
                mv.visitLineNumber(lineNumber, l);
            }
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 1);
            mv.visitEnd();
            return this;
        }

        public ClassSpec addPlainMethod(int access, String name, String desc, int lineNumber, String extraAnnotationDesc) {
            MethodVisitor mv = cw.visitMethod(access, name, desc, null, null);
            if (extraAnnotationDesc != null) {
                AnnotationVisitor av = mv.visitAnnotation(extraAnnotationDesc, true);
                av.visitEnd();
            }
            mv.visitCode();
            if (lineNumber > 0) {
                Label l = new Label();
                mv.visitLabel(l);
                mv.visitLineNumber(lineNumber, l);
            }
            mv.visitInsn(Opcodes.RETURN);
            mv.visitMaxs(0, 1);
            mv.visitEnd();
            return this;
        }

        private static void writeRequestMapping(AnnotationVisitor av, String[] paths,
                                                String[] httpMethods, String[] params) {
            if (paths != null) {
                AnnotationVisitor arr = av.visitArray("value");
                for (String p : paths) {
                    arr.visit(null, p);
                }
                arr.visitEnd();
            }
            if (httpMethods != null) {
                AnnotationVisitor arr = av.visitArray("method");
                for (String m : httpMethods) {
                    arr.visitEnum(null, RM_METHOD_DESC, m);
                }
                arr.visitEnd();
            }
            if (params != null) {
                AnnotationVisitor arr = av.visitArray("params");
                for (String p : params) {
                    arr.visit(null, p);
                }
                arr.visitEnd();
            }
            av.visitEnd();
        }

        public byte[] toBytes() {
            cw.visitEnd();
            return cw.toByteArray();
        }

        public String getInternalName() {
            return internalName;
        }
    }
}
