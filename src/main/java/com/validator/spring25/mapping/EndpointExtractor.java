package com.validator.spring25.mapping;

import com.validator.spring25.bytecode.BytecodeIndex;
import com.validator.spring25.context.AntPathMatcher;
import com.validator.spring25.context.ContextGraph;
import com.validator.spring25.model.AnnotationData;
import com.validator.spring25.model.ClassMetadata;
import com.validator.spring25.model.MethodMetadata;
import com.validator.spring25.model.SourceLocation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Extracts all @RequestMapping endpoints and URL diagnostics from @Controller beans,
 * faithfully handling superclass/interface inheritance, bridge/synthetic method exclusion,
 * and Spring 2.5 path combination semantics.
 */
public final class EndpointExtractor {

    private static final Set<String> NON_HANDLER_METHOD_ANNOTATIONS = new HashSet<String>(Arrays.asList(
            "org.springframework.web.bind.annotation.InitBinder",
            "org.springframework.web.bind.annotation.ModelAttribute",
            "org.springframework.web.bind.annotation.ExceptionHandler",
            "javax.annotation.PostConstruct",
            "javax.annotation.PreDestroy",
            "org.springframework.beans.factory.annotation.Autowired",
            "org.springframework.beans.factory.annotation.Required"
    ));

    private static final Set<String> OBJECT_AND_LIFECYCLE_METHODS = new HashSet<String>(Arrays.asList(
            "toString", "equals", "hashCode", "clone", "finalize",
            "afterPropertiesSet", "destroy",
            "setApplicationContext", "setServletContext", "setBeanFactory", "setBeanName",
            "setMessageSource", "setResourceLoader", "setEnvironment"
    ));

    private final BytecodeIndex bytecodeIndex;
    private final Collection<String> mappingAnnotations;
    private final List<String> ignoreMethodPatterns;
    private final AntPathMatcher antMatcher = new AntPathMatcher();

    public EndpointExtractor(BytecodeIndex bytecodeIndex,
                             Collection<String> mappingAnnotations,
                             List<String> ignoreMethodPatterns) {
        this.bytecodeIndex = bytecodeIndex;
        this.mappingAnnotations = mappingAnnotations;
        this.ignoreMethodPatterns = ignoreMethodPatterns == null
                ? Collections.<String>emptyList()
                : ignoreMethodPatterns;
    }

    public List<EndpointModel.ControllerMappingSummary> extractForContext(ContextGraph.SpringContextModel context) {
        List<EndpointModel.ControllerMappingSummary> summaries = new ArrayList<EndpointModel.ControllerMappingSummary>();
        for (ContextGraph.BeanRegistration bean : context.getControllerBeans()) {
            ClassMetadata cls = bean.getClassMetadata();
            if (cls == null) {
                cls = bytecodeIndex.getClassMetadata(bean.getClassName());
            }
            if (cls == null) {
                continue;
            }
            summaries.add(extractForController(context, bean, cls));
        }
        return summaries;
    }

    private EndpointModel.ControllerMappingSummary extractForController(
            ContextGraph.SpringContextModel context,
            ContextGraph.BeanRegistration bean,
            ClassMetadata cls) {

        List<EndpointModel.EndpointMapping> endpoints = new ArrayList<EndpointModel.EndpointMapping>();
        List<EndpointModel.EmptyPathOccurrence> emptyPaths = new ArrayList<EndpointModel.EmptyPathOccurrence>();
        List<EndpointModel.MalformedPathOccurrence> malformedPaths = new ArrayList<EndpointModel.MalformedPathOccurrence>();
        List<EndpointModel.UnmappedPublicMethod> unmappedPublicMethods = new ArrayList<EndpointModel.UnmappedPublicMethod>();

        // 1. Class-level @RequestMapping (inherited from superclass/interfaces if not directly declared)
        AnnotationData classMapping = findClassMappingAnnotation(cls);
        List<String> classPaths = new ArrayList<String>();
        Set<String> classHttpMethods = new LinkedHashSet<String>();
        Set<EndpointModel.ParamCondition> classParams = new LinkedHashSet<EndpointModel.ParamCondition>();

        if (classMapping != null) {
            List<String> rawClassVals = extractPaths(classMapping);
            for (String raw : rawClassVals) {
                if (raw == null || raw.trim().isEmpty()) {
                    emptyPaths.add(new EndpointModel.EmptyPathOccurrence(
                            "Class-level @RequestMapping contains an empty/blank path", cls.toLocation()));
                } else {
                    String bad = AntPathNormalizer.findMalformedReason(raw);
                    if (bad != null) {
                        malformedPaths.add(new EndpointModel.MalformedPathOccurrence(raw, bad, cls.toLocation()));
                    }
                    classPaths.add(AntPathNormalizer.normalize(raw));
                }
            }
            classHttpMethods.addAll(classMapping.getEnumConstantNames("method"));
            for (String p : classMapping.getStringList("params")) {
                if (!p.trim().isEmpty()) {
                    classParams.add(EndpointModel.ParamCondition.parse(p));
                }
            }
        }

        // 2. Collect methods across superclass chain (concrete subclass overrides superclass methods by name+descriptor)
        List<ClassMetadata> hierarchy = bytecodeIndex.getSuperclassChain(cls);
        Map<String, DeclaredMethod> effectiveMethods = new LinkedHashMap<String, DeclaredMethod>();
        for (ClassMetadata level : hierarchy) {
            for (MethodMetadata m : level.getMethods()) {
                if (m.isConstructorOrInitializer() || m.isStatic() || m.isBridge() || m.isSynthetic()) {
                    continue;
                }
                String sigKey = m.getOverrideKey();
                if (!effectiveMethods.containsKey(sigKey)) {
                    effectiveMethods.put(sigKey, new DeclaredMethod(level, m));
                }
            }
        }

        int handlerMethodCount = 0;

        for (DeclaredMethod dm : effectiveMethods.values()) {
            MethodMetadata method = dm.method;
            ClassMetadata declaringClass = dm.declaringClass;
            if (method.isAbstract()) {
                continue;
            }

            AnnotationData methodMapping = findMethodMappingAnnotation(cls, declaringClass, method);
            SourceLocation methodLoc = SourceLocation.forMethod(
                    cls.getClassName(),
                    method.getName(),
                    declaringClass.getSourceFile(),
                    method.getFirstLineNumber(),
                    declaringClass.getArchiveSource());

            if (methodMapping == null) {
                // Candidate for M004 (unmapped public method declared on concrete class)
                if (declaringClass.getClassName().equals(cls.getClassName())
                        && method.isPublic()
                        && !isExcludedFromUnmappedCheck(method)) {
                    unmappedPublicMethods.add(new EndpointModel.UnmappedPublicMethod(
                            method.getName(), method.getDescriptor(), methodLoc));
                }
                continue;
            }

            handlerMethodCount++;

            Set<String> effectiveMethodsSet = new LinkedHashSet<String>();
            List<String> methodHttp = methodMapping.getEnumConstantNames("method");
            if (!methodHttp.isEmpty()) {
                effectiveMethodsSet.addAll(methodHttp);
            } else {
                effectiveMethodsSet.addAll(classHttpMethods);
            }

            Set<EndpointModel.ParamCondition> effectiveParams = new LinkedHashSet<EndpointModel.ParamCondition>(classParams);
            for (String p : methodMapping.getStringList("params")) {
                if (!p.trim().isEmpty()) {
                    effectiveParams.add(EndpointModel.ParamCondition.parse(p));
                }
            }

            List<String> rawMethodVals = extractPaths(methodMapping);
            List<String> nonBlankMethodPaths = new ArrayList<String>();
            boolean hadBlankEntry = false;
            for (String raw : rawMethodVals) {
                if (raw == null || raw.trim().isEmpty()) {
                    hadBlankEntry = true;
                } else {
                    String bad = AntPathNormalizer.findMalformedReason(raw);
                    if (bad != null) {
                        malformedPaths.add(new EndpointModel.MalformedPathOccurrence(raw, bad, methodLoc));
                    }
                    nonBlankMethodPaths.add(raw.trim());
                }
            }

            if (hadBlankEntry) {
                emptyPaths.add(new EndpointModel.EmptyPathOccurrence(
                        "Method @RequestMapping contains an empty/blank path value", methodLoc));
            }

            if (nonBlankMethodPaths.isEmpty()) {
                if (classPaths.isEmpty()) {
                    // Neither class nor method defines a URL path -> M002
                    if (!hadBlankEntry) {
                        emptyPaths.add(new EndpointModel.EmptyPathOccurrence(
                                "Method has @RequestMapping without URL value and controller has no class-level URL",
                                methodLoc));
                    }
                } else {
                    // Valid Spring 2.5 pattern: class has @RequestMapping("/users"), method has @RequestMapping(method=GET)
                    for (String cp : classPaths) {
                        addEndpoint(endpoints, context, bean, cls, declaringClass, method,
                                cp, cp, effectiveMethodsSet, effectiveParams, methodLoc);
                    }
                }
            } else {
                if (classPaths.isEmpty()) {
                    for (String mp : nonBlankMethodPaths) {
                        String norm = AntPathNormalizer.normalize(mp);
                        addEndpoint(endpoints, context, bean, cls, declaringClass, method,
                                mp, norm, effectiveMethodsSet, effectiveParams, methodLoc);
                    }
                } else {
                    for (String cp : classPaths) {
                        for (String mp : nonBlankMethodPaths) {
                            String combined = AntPathNormalizer.combine(cp, mp);
                            addEndpoint(endpoints, context, bean, cls, declaringClass, method,
                                    cp + " + " + mp, combined, effectiveMethodsSet, effectiveParams, methodLoc);
                        }
                    }
                }
            }
        }

        return new EndpointModel.ControllerMappingSummary(
                context.getName(),
                bean.getBeanName(),
                cls.getClassName(),
                cls.toLocation(),
                classPaths,
                handlerMethodCount,
                endpoints,
                emptyPaths,
                malformedPaths,
                unmappedPublicMethods);
    }

    private void addEndpoint(List<EndpointModel.EndpointMapping> endpoints,
                             ContextGraph.SpringContextModel context,
                             ContextGraph.BeanRegistration bean,
                             ClassMetadata ownerClass,
                             ClassMetadata declaringClass,
                             MethodMetadata method,
                             String rawPath,
                             String normalizedPath,
                             Set<String> httpMethods,
                             Set<EndpointModel.ParamCondition> params,
                             SourceLocation methodLoc) {
        List<String> fullPaths = new ArrayList<String>();
        List<String> servletPatterns = context.getServletUrlPatterns();
        if (servletPatterns.isEmpty()) {
            fullPaths.add(normalizedPath);
        } else {
            for (String sp : servletPatterns) {
                fullPaths.add(AntPathNormalizer.applyServletPatternPrefix(sp, normalizedPath));
            }
        }
        endpoints.add(new EndpointModel.EndpointMapping(
                context.getName(),
                bean.getBeanName(),
                ownerClass.getClassName(),
                declaringClass.getClassName(),
                method.getName(),
                method.getDescriptor(),
                rawPath,
                normalizedPath,
                fullPaths,
                httpMethods,
                params,
                methodLoc));
    }

    private AnnotationData findClassMappingAnnotation(ClassMetadata cls) {
        for (String ann : mappingAnnotations) {
            AnnotationData found = bytecodeIndex.findAnnotationOnTypeHierarchy(cls, ann);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private AnnotationData findMethodMappingAnnotation(ClassMetadata concreteClass,
                                                       ClassMetadata declaringClass,
                                                       MethodMetadata method) {
        // 1. Direct annotation on the method
        for (String ann : mappingAnnotations) {
            AnnotationData direct = method.getAnnotation(ann);
            if (direct != null) {
                return direct;
            }
        }
        // 2. Check overridden superclass & interface methods (Spring AnnotationUtils.findAnnotation)
        String overrideKey = method.getOverrideKey();
        List<ClassMetadata> hierarchy = bytecodeIndex.getSuperclassChain(concreteClass);
        for (ClassMetadata superCls : hierarchy) {
            if (!superCls.getClassName().equals(declaringClass.getClassName())) {
                AnnotationData fromSuper = findMethodAnnotationOnClass(superCls, overrideKey);
                if (fromSuper != null) {
                    return fromSuper;
                }
            }
            for (String ifaceName : superCls.getInterfaces()) {
                ClassMetadata iface = bytecodeIndex.getClassMetadata(ifaceName);
                AnnotationData fromIface = findMethodAnnotationOnInterfaceTree(iface, overrideKey, new HashSet<String>());
                if (fromIface != null) {
                    return fromIface;
                }
            }
        }
        return null;
    }

    private AnnotationData findMethodAnnotationOnInterfaceTree(ClassMetadata iface, String sigKey, Set<String> visited) {
        if (iface == null || !visited.add(iface.getClassName())) {
            return null;
        }
        AnnotationData found = findMethodAnnotationOnClass(iface, sigKey);
        if (found != null) {
            return found;
        }
        for (String parentIface : iface.getInterfaces()) {
            ClassMetadata p = bytecodeIndex.getClassMetadata(parentIface);
            AnnotationData pf = findMethodAnnotationOnInterfaceTree(p, sigKey, visited);
            if (pf != null) {
                return pf;
            }
        }
        return null;
    }

    private AnnotationData findMethodAnnotationOnClass(ClassMetadata cls, String overrideKey) {
        for (MethodMetadata m : cls.getMethods()) {
            if (overrideKey.equals(m.getOverrideKey())) {
                for (String ann : mappingAnnotations) {
                    AnnotationData found = m.getAnnotation(ann);
                    if (found != null) {
                        return found;
                    }
                }
            }
        }
        return null;
    }

    private List<String> extractPaths(AnnotationData mapping) {
        List<String> paths = mapping.getStringList("value");
        if (paths.isEmpty() && mapping.hasAttribute("path")) {
            paths = mapping.getStringList("path");
        }
        return paths;
    }

    private boolean isExcludedFromUnmappedCheck(MethodMetadata method) {
        String name = method.getName();
        if (OBJECT_AND_LIFECYCLE_METHODS.contains(name)) {
            return true;
        }
        // Standard JavaBean getters / setters (e.g. setter injection in Spring 2.5 XML/autowiring)
        if ((name.startsWith("set") && name.length() > 3 && Character.isUpperCase(name.charAt(3)))
                || (name.startsWith("get") && name.length() > 3 && Character.isUpperCase(name.charAt(3)))
                || (name.startsWith("is") && name.length() > 2 && Character.isUpperCase(name.charAt(2)))) {
            return true;
        }
        for (String nonHandlerAnn : NON_HANDLER_METHOD_ANNOTATIONS) {
            if (method.getAnnotation(nonHandlerAnn) != null) {
                return true;
            }
        }
        for (String pattern : ignoreMethodPatterns) {
            if (antMatcher.match(pattern, name)) {
                return true;
            }
        }
        return false;
    }

    private static final class DeclaredMethod {
        final ClassMetadata declaringClass;
        final MethodMetadata method;

        DeclaredMethod(ClassMetadata declaringClass, MethodMetadata method) {
            this.declaringClass = declaringClass;
            this.method = method;
        }
    }
}
