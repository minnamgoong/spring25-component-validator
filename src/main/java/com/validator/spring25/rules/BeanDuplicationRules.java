package com.validator.spring25.rules;

import com.validator.spring25.bytecode.BytecodeIndex;
import com.validator.spring25.context.ContextGraph;
import com.validator.spring25.model.ClassMetadata;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.model.ValidationIssue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bean Duplication Detection Rules (B001 ~ B004):
 * - B001: Duplicate Bean Name in the same Spring Context (component-scan / explicit XML)
 * - B002: Controller double-registered in BOTH Root Context and DispatcherServlet Context
 * - B003: Inconsistent stereotype bean names on the same class
 * - B004: Duplicate class (same FQCN) across WEB-INF/classes and WEB-INF/lib/*.jar
 */
public final class BeanDuplicationRules {

    public static final String B001 = "B001";
    public static final String B002 = "B002";
    public static final String B003 = "B003";
    public static final String B004 = "B004";

    public List<ValidationIssue> evaluate(ContextGraph graph, BytecodeIndex bytecodeIndex) {
        List<ValidationIssue> issues = new ArrayList<ValidationIssue>();

        // B001 & B003 per context
        for (ContextGraph.SpringContextModel ctx : graph.getAllContexts()) {
            checkDuplicateBeanNamesInContext(ctx, issues);
            checkDuplicateClassDifferentBeanNames(ctx, issues);
            checkInconsistentStereotypeNames(ctx, issues);
        }

        // B002: Root vs Servlet double registration
        checkRootServletDoubleScan(graph, issues);

        // B004: Duplicate FQCN in archive classpath
        checkDuplicateClassesInArchive(bytecodeIndex, issues);

        return issues;
    }

    private void checkDuplicateBeanNamesInContext(ContextGraph.SpringContextModel ctx,
                                                  List<ValidationIssue> issues) {
        for (Map.Entry<String, List<ContextGraph.BeanRegistration>> entry : ctx.getBeansByName().entrySet()) {
            String beanName = entry.getKey();
            List<ContextGraph.BeanRegistration> regs = entry.getValue();
            if (regs.size() < 2) {
                continue;
            }

            boolean anyController = false;
            int componentScanCount = 0;
            for (ContextGraph.BeanRegistration r : regs) {
                if (r.isController()) {
                    anyController = true;
                }
                if (r.getSource() == ContextGraph.RegistrationSource.COMPONENT_SCAN) {
                    componentScanCount++;
                }
            }

            // In Spring 2.5.x, allowBeanDefinitionOverriding=true by default:
            // Explicit XML <bean id="..."> overriding another XML <bean id="..."> (e.g., RmiProxyFactoryBean, DataSource)
            // loads cleanly at startup. Only flag:
            //   1) 2+ component-scan beans colliding on the same name (throws ConflictingBeanDefinitionException), OR
            //   2) Any collision involving a @Controller bean (scan vs scan, scan vs XML, or XML vs XML controller).
            if (componentScanCount < 2 && !anyController) {
                continue;
            }

            ContextGraph.BeanRegistration first = regs.get(0);
            List<SourceLocation> related = new ArrayList<SourceLocation>();
            StringBuilder classList = new StringBuilder();
            classList.append(first.getClassName());
            for (int i = 1; i < regs.size(); i++) {
                ContextGraph.BeanRegistration other = regs.get(i);
                related.add(other.getClassLocation());
                classList.append(", ").append(other.getClassName());
            }

            List<String> sortedNames = new ArrayList<String>(regs.size());
            for (ContextGraph.BeanRegistration r : regs) {
                sortedNames.add(r.getClassName());
            }
            Collections.sort(sortedNames);

            String scopeNote = anyController ? "Controller bean name" : "Component-scanned bean name";
            String msg = scopeNote + " '" + beanName + "' is duplicated in context [" + ctx.getName()
                    + "] across " + regs.size() + " definitions: " + classList
                    + " (causes ConflictingBeanDefinitionException or controller conflict on startup).";
            String fp = B001 + "|" + ctx.getName() + "|" + beanName + "|" + String.join(",", sortedNames);
            issues.add(new ValidationIssue(
                    B001, "DUPLICATE_BEAN_NAME", Severity.ERROR, ctx.getName(),
                    msg, first.getClassLocation(), related, fp));
        }
    }

    private void checkDuplicateClassDifferentBeanNames(ContextGraph.SpringContextModel ctx,
                                                       List<ValidationIssue> issues) {
        for (Map.Entry<String, List<ContextGraph.BeanRegistration>> entry : ctx.getBeansByClassName().entrySet()) {
            List<ContextGraph.BeanRegistration> regs = entry.getValue();
            if (regs.size() < 2) {
                continue;
            }
            ContextGraph.BeanRegistration first = regs.get(0);
            if (!first.isController()) {
                continue;
            }
            // Collect distinct bean names for the same controller class
            Map<String, ContextGraph.BeanRegistration> byName = new LinkedHashMap<String, ContextGraph.BeanRegistration>();
            for (ContextGraph.BeanRegistration r : regs) {
                byName.put(r.getBeanName(), r);
            }
            if (byName.size() < 2) {
                continue;
            }
            List<SourceLocation> related = new ArrayList<SourceLocation>();
            for (ContextGraph.BeanRegistration r : regs) {
                related.add(r.getRegistrationLocation());
            }
            String msg = "Controller class " + first.getClassName() + " is registered multiple times in context ["
                    + ctx.getName() + "] under different bean names: " + byName.keySet() + ".";
            String fp = B001 + "|SAME_CLASS|" + ctx.getName() + "|" + first.getClassName();
            issues.add(new ValidationIssue(
                    B001, "DUPLICATE_BEAN_NAME", Severity.ERROR, ctx.getName(),
                    msg, first.getClassLocation(), related, fp));
        }
    }

    private void checkInconsistentStereotypeNames(ContextGraph.SpringContextModel ctx,
                                                  List<ValidationIssue> issues) {
        for (ContextGraph.BeanRegistration reg : ctx.getBeans()) {
            if (!reg.getConflictingStereotypeNames().isEmpty()) {
                String msg = "Class " + reg.getClassName() + " declares conflicting stereotype bean names: "
                        + reg.getConflictingStereotypeNames()
                        + " (throws IllegalStateException during component-scan).";
                String fp = B003 + "|" + ctx.getName() + "|" + reg.getClassName();
                issues.add(new ValidationIssue(
                        B003, "INCONSISTENT_STEREOTYPE_NAME", Severity.ERROR, ctx.getName(),
                        msg, reg.getClassLocation(), Collections.<SourceLocation>emptyList(), fp));
            }
        }
    }

    private void checkRootServletDoubleScan(ContextGraph graph, List<ValidationIssue> issues) {
        ContextGraph.SpringContextModel root = graph.getRootContext();
        if (root == null) {
            return;
        }
        Map<String, ContextGraph.BeanRegistration> rootControllers = new LinkedHashMap<String, ContextGraph.BeanRegistration>();
        for (ContextGraph.BeanRegistration reg : root.getControllerBeans()) {
            rootControllers.put(reg.getClassName(), reg);
        }
        if (rootControllers.isEmpty()) {
            return;
        }
        for (ContextGraph.SpringContextModel servlet : graph.getServletContexts()) {
            for (ContextGraph.BeanRegistration servletCtrl : servlet.getControllerBeans()) {
                ContextGraph.BeanRegistration rootCtrl = rootControllers.get(servletCtrl.getClassName());
                if (rootCtrl != null) {
                    List<SourceLocation> related = new ArrayList<SourceLocation>();
                    if (rootCtrl.getRegistrationLocation() != null) {
                        related.add(rootCtrl.getRegistrationLocation());
                    }
                    if (servletCtrl.getRegistrationLocation() != null) {
                        related.add(servletCtrl.getRegistrationLocation());
                    }
                    String msg = "Controller " + servletCtrl.getClassName() + " (bean '" + servletCtrl.getBeanName()
                            + "') is registered in BOTH Root context and DispatcherServlet [" + servlet.getName()
                            + "]. Add <context:exclude-filter type=\"annotation\" expression=\"org.springframework.stereotype.Controller\"/> to Root context.";
                    String fp = B002 + "|" + servlet.getName() + "|" + servletCtrl.getClassName();
                    issues.add(new ValidationIssue(
                            B002, "ROOT_SERVLET_DOUBLE_SCAN", Severity.ERROR, servlet.getName(),
                            msg, servletCtrl.getClassLocation(), related, fp));
                }
            }
        }
    }

    private void checkDuplicateClassesInArchive(BytecodeIndex bytecodeIndex, List<ValidationIssue> issues) {
        for (Map.Entry<String, List<ClassMetadata>> entry : bytecodeIndex.getDuplicateClassLocations().entrySet()) {
            String fqcn = entry.getKey();
            List<ClassMetadata> copies = entry.getValue();
            if (copies.size() < 2) {
                continue;
            }
            ClassMetadata first = copies.get(0);
            List<SourceLocation> related = new ArrayList<SourceLocation>();
            StringBuilder sources = new StringBuilder();
            sources.append(first.getArchiveSource());
            for (int i = 1; i < copies.size(); i++) {
                related.add(copies.get(i).toLocation());
                sources.append(", ").append(copies.get(i).getArchiveSource());
            }
            String msg = "Duplicate class " + fqcn + " found in multiple archive locations: " + sources
                    + " (risk of classpath shadowing and unexpected bean/URL behavior).";
            String fp = B004 + "|" + fqcn;
            issues.add(new ValidationIssue(
                    B004, "DUPLICATE_CLASS_IN_WAR", Severity.WARN, "classpath",
                    msg, first.toLocation(), related, fp));
        }
    }
}
