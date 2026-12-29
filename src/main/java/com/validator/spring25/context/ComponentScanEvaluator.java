package com.validator.spring25.context;

import com.validator.spring25.bytecode.BytecodeIndex;
import com.validator.spring25.model.AnnotationData;
import com.validator.spring25.model.ClassMetadata;

import java.beans.Introspector;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Evaluates Spring 2.5 <context:component-scan> rules faithfully:
 * 1. Package prefix match
 * 2. Concrete & independent class check (excludes interfaces, abstract classes, non-static inner classes)
 * 3. exclude-filter evaluated BEFORE include-filter
 * 4. Default filters include @Component and meta-annotated stereotypes (@Controller, @Service, @Repository)
 * 5. Bean name generated via explicit stereotype value() or Introspector.decapitalize(shortClassName)
 */
public final class ComponentScanEvaluator {

    private final BytecodeIndex bytecodeIndex;
    private final Collection<String> controllerAnnotations;
    private final boolean defaultUseFqcnBeanName;
    private final AntPathMatcher pathMatcher = new AntPathMatcher("/");

    public ComponentScanEvaluator(BytecodeIndex bytecodeIndex,
                                  Collection<String> controllerAnnotations,
                                  boolean defaultUseFqcnBeanName) {
        this.bytecodeIndex = bytecodeIndex;
        this.controllerAnnotations = controllerAnnotations;
        this.defaultUseFqcnBeanName = defaultUseFqcnBeanName;
    }

    public List<ContextGraph.BeanRegistration> evaluate(
            List<SpringXmlParser.ComponentScanConfig> scans,
            List<SpringXmlParser.ExplicitBeanConfig> explicitBeans) {

        List<ContextGraph.BeanRegistration> registrations = new ArrayList<ContextGraph.BeanRegistration>();
        // Deduplicate same (beanName, className) across overlapping component-scans in the same context,
        // matching Spring's ClassPathBeanDefinitionScanner.checkCandidate() compatibility check.
        Set<String> seenScanClassAndName = new LinkedHashSet<String>();

        for (SpringXmlParser.ComponentScanConfig scan : scans) {
            boolean useFqcn = defaultUseFqcnBeanName
                    || (scan.getNameGeneratorClass() != null
                    && scan.getNameGeneratorClass().contains("FullyQualified"));

            for (ClassMetadata cls : bytecodeIndex.getScannedClasses()) {
                if (!cls.isConcreteCandidate()) {
                    continue;
                }
                if (!matchesAnyBasePackage(cls.getClassName(), scan.getBasePackages())) {
                    continue;
                }
                if (!matchesScanFilters(cls, scan)) {
                    continue;
                }

                BeanNameResult nameResult = determineBeanName(cls, useFqcn);
                String dedupeKey = nameResult.beanName + "::" + cls.getClassName();
                if (!seenScanClassAndName.add(dedupeKey)) {
                    continue;
                }

                boolean isController = bytecodeIndex.isControllerClass(cls, controllerAnnotations);
                registrations.add(new ContextGraph.BeanRegistration(
                        nameResult.beanName,
                        Collections.<String>emptySet(),
                        cls.getClassName(),
                        cls,
                        isController,
                        ContextGraph.RegistrationSource.COMPONENT_SCAN,
                        cls.toLocation(),
                        scan.getLocation(),
                        nameResult.conflictingNames));
            }
        }

        // Also register explicit XML <bean> definitions (if any exist alongside component-scan)
        if (explicitBeans != null) {
            Map<String, Integer> anonymousCounters = new LinkedHashMap<String, Integer>();
            for (SpringXmlParser.ExplicitBeanConfig xmlBean : explicitBeans) {
                if (xmlBean.isAbstractBean()) {
                    continue;
                }
                ClassMetadata cls = bytecodeIndex.getClassMetadata(xmlBean.getClassName());
                boolean isController = cls != null && bytecodeIndex.isControllerClass(cls, controllerAnnotations);
                String beanName = xmlBean.getId();
                if (beanName == null || beanName.isEmpty()) {
                    Integer count = anonymousCounters.get(xmlBean.getClassName());
                    int idx = (count == null) ? 0 : count.intValue();
                    anonymousCounters.put(xmlBean.getClassName(), Integer.valueOf(idx + 1));
                    beanName = xmlBean.getClassName() + "#" + idx;
                }
                registrations.add(new ContextGraph.BeanRegistration(
                        beanName,
                        new LinkedHashSet<String>(xmlBean.getAliases()),
                        xmlBean.getClassName(),
                        cls,
                        isController,
                        ContextGraph.RegistrationSource.XML_BEAN,
                        cls != null ? cls.toLocation() : xmlBean.getLocation(),
                        xmlBean.getLocation(),
                        Collections.<String>emptyList()));
            }
        }

        return registrations;
    }

    private boolean matchesAnyBasePackage(String className, List<String> basePackages) {
        if (basePackages == null || basePackages.isEmpty()) {
            return true;
        }
        String internalName = className.replace('.', '/');
        for (String pkg : basePackages) {
            if (pkg == null || pkg.isEmpty() || "*".equals(pkg) || "**".equals(pkg)) {
                return true;
            }
            String pathPkg = pkg.trim().replace('.', '/');
            while (pathPkg.endsWith("/")) {
                pathPkg = pathPkg.substring(0, pathPkg.length() - 1);
            }
            if (pathMatcher.isPattern(pathPkg)) {
                if (pathMatcher.match(pathPkg + "/**", internalName)) {
                    return true;
                }
            } else {
                if (internalName.startsWith(pathPkg + "/")) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean matchesScanFilters(ClassMetadata cls, SpringXmlParser.ComponentScanConfig scan) {
        // 1. Exclude filters ALWAYS take precedence in Spring
        for (SpringXmlParser.FilterConfig exclude : scan.getExcludeFilters()) {
            if (matchesFilter(cls, exclude)) {
                return false;
            }
        }

        // 2. Explicit include filters
        for (SpringXmlParser.FilterConfig include : scan.getIncludeFilters()) {
            if (matchesFilter(cls, include)) {
                return true;
            }
        }

        // 3. Default filters (@Component and meta-annotated @Controller, @Service, @Repository)
        if (scan.isUseDefaultFilters()) {
            if (bytecodeIndex.hasAnnotationOrMeta(cls, BytecodeIndex.SPRING_COMPONENT)) {
                return true;
            }
            for (String ctrlAnn : controllerAnnotations) {
                if (bytecodeIndex.hasAnnotationOrMeta(cls, ctrlAnn)) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean matchesFilter(ClassMetadata cls, SpringXmlParser.FilterConfig filter) {
        String type = filter.getType();
        String expr = filter.getExpression();
        if (type == null || expr == null || expr.isEmpty()) {
            return false;
        }
        if ("annotation".equals(type)) {
            return bytecodeIndex.hasAnnotationOrMeta(cls, expr);
        } else if ("assignable".equals(type)) {
            return bytecodeIndex.isAssignableTo(cls, expr);
        } else if ("regex".equals(type)) {
            return Pattern.matches(expr, cls.getClassName());
        } else if ("aspectj".equals(type)) {
            return matchesAspectjTypePattern(expr, cls.getClassName());
        }
        return false;
    }

    private boolean matchesAspectjTypePattern(String expr, String className) {
        // Support Spring XML AspectJ type patterns like com.app..*Controller or com.app.web.*
        // Protect ".." before replacing "*" so ".*" is not corrupted into "[^.]*"
        String cleaned = expr.trim();
        if (cleaned.endsWith("+")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        final String DOUBLE_DOT_TOKEN = "\u0000DD\u0000";
        String regex = cleaned
                .replace("..", DOUBLE_DOT_TOKEN)
                .replace(".", "\\.")
                .replace("$", "\\$")
                .replace("*", "[^.]*")
                .replace(DOUBLE_DOT_TOKEN, "(\\..*\\.|\\.)");
        return Pattern.matches(regex, className);
    }

    static final class BeanNameResult {
        final String beanName;
        final List<String> conflictingNames;

        BeanNameResult(String beanName, List<String> conflictingNames) {
            this.beanName = beanName;
            this.conflictingNames = conflictingNames;
        }
    }

    BeanNameResult determineBeanName(ClassMetadata cls, boolean useFqcn) {
        // Collect explicit non-empty value() from all stereotype annotations (@Component or meta-annotated)
        Map<String, String> stereotypeNames = new LinkedHashMap<String, String>();
        for (Map.Entry<String, AnnotationData> entry : cls.getAnnotations().entrySet()) {
            String annFqcn = entry.getKey();
            if (isStereotypeAnnotation(annFqcn)) {
                String val = entry.getValue().getString("value");
                if (val != null && !val.trim().isEmpty()) {
                    stereotypeNames.put(annFqcn, val.trim());
                }
            }
        }

        Set<String> distinctExplicitNames = new LinkedHashSet<String>(stereotypeNames.values());
        if (distinctExplicitNames.size() == 1) {
            return new BeanNameResult(distinctExplicitNames.iterator().next(), Collections.<String>emptyList());
        } else if (distinctExplicitNames.size() > 1) {
            String first = distinctExplicitNames.iterator().next();
            return new BeanNameResult(first, new ArrayList<String>(distinctExplicitNames));
        }

        if (useFqcn) {
            return new BeanNameResult(cls.getClassName(), Collections.<String>emptyList());
        }
        return new BeanNameResult(defaultSpringBeanName(cls.getClassName()), Collections.<String>emptyList());
    }

    private boolean isStereotypeAnnotation(String annFqcn) {
        if (BytecodeIndex.SPRING_COMPONENT.equals(annFqcn)
                || BytecodeIndex.SPRING_CONTROLLER.equals(annFqcn)
                || BytecodeIndex.SPRING_SERVICE.equals(annFqcn)
                || BytecodeIndex.SPRING_REPOSITORY.equals(annFqcn)
                || controllerAnnotations.contains(annFqcn)) {
            return true;
        }
        ClassMetadata annMeta = bytecodeIndex.getClassMetadata(annFqcn);
        return annMeta != null && bytecodeIndex.hasAnnotationOrMeta(annMeta, BytecodeIndex.SPRING_COMPONENT);
    }

    /**
     * Exact equivalent of Spring's AnnotationBeanNameGenerator.buildDefaultBeanName():
     * Introspector.decapitalize(ClassUtils.getShortName(className))
     */
    public static String defaultSpringBeanName(String fqcn) {
        int lastDot = fqcn.lastIndexOf('.');
        String shortName = (lastDot >= 0) ? fqcn.substring(lastDot + 1) : fqcn;
        shortName = shortName.replace('$', '.');
        return Introspector.decapitalize(shortName);
    }
}
