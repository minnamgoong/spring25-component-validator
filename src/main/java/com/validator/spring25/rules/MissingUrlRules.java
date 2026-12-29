package com.validator.spring25.rules;

import com.validator.spring25.bytecode.BytecodeIndex;
import com.validator.spring25.context.ContextGraph;
import com.validator.spring25.mapping.EndpointModel;
import com.validator.spring25.model.ClassMetadata;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.model.ValidationIssue;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Missing / Invalid URL Mapping Detection Rules (M001 ~ M006):
 * - M001: Registered @Controller has zero valid mapped URLs
 * - M002: @RequestMapping has empty/blank URL path (or method has no value while class has no URL)
 * - M003: Class has @RequestMapping("/path") but zero @RequestMapping handler methods
 * - M004: Public instance method in @Controller is missing @RequestMapping
 * - M005: @Controller class exists in archive/classes but is NOT registered in any Spring Context
 * - M006: Malformed URL pattern syntax (whitespace, unbalanced braces, duplicate slashes)
 */
public final class MissingUrlRules {

    public static final String M001 = "M001";
    public static final String M002 = "M002";
    public static final String M003 = "M003";
    public static final String M004 = "M004";
    public static final String M005 = "M005";
    public static final String M006 = "M006";

    private final Collection<String> controllerAnnotations;

    public MissingUrlRules(Collection<String> controllerAnnotations) {
        this.controllerAnnotations = controllerAnnotations;
    }

    public List<ValidationIssue> evaluate(
            ContextGraph graph,
            BytecodeIndex bytecodeIndex,
            Map<ContextGraph.SpringContextModel, List<EndpointModel.ControllerMappingSummary>> summariesByContext) {

        List<ValidationIssue> issues = new ArrayList<ValidationIssue>();

        for (Map.Entry<ContextGraph.SpringContextModel, List<EndpointModel.ControllerMappingSummary>> entry
                : summariesByContext.entrySet()) {
            String ctxName = entry.getKey().getName();
            for (EndpointModel.ControllerMappingSummary summary : entry.getValue()) {

                // M002: Empty/blank @RequestMapping path occurrences
                for (EndpointModel.EmptyPathOccurrence empty : summary.getEmptyPathOccurrences()) {
                    String msg = empty.getDetail() + " in " + summary.getClassName() + ".";
                    String fp = M002 + "|" + ctxName + "|" + empty.getLocation().getSymbol();
                    issues.add(new ValidationIssue(
                            M002, "EMPTY_MAPPING_PATH", Severity.ERROR, ctxName,
                            msg, empty.getLocation(), Collections.<SourceLocation>emptyList(), fp));
                }

                // M003: Class-level URL present but 0 @RequestMapping methods
                if (!summary.getClassLevelPaths().isEmpty() && summary.getHandlerMethodCount() == 0) {
                    String msg = "Controller " + summary.getClassName() + " declares class-level @RequestMapping("
                            + summary.getClassLevelPaths() + ") but has NO @RequestMapping handler methods "
                            + "(requests will fail at runtime with NoSuchRequestHandlingMethodException).";
                    String fp = M003 + "|" + ctxName + "|" + summary.getClassName();
                    issues.add(new ValidationIssue(
                            M003, "CLASS_URL_WITHOUT_HANDLER_METHOD", Severity.ERROR, ctxName,
                            msg, summary.getClassLocation(), Collections.<SourceLocation>emptyList(), fp));
                } else if (summary.getEndpoints().isEmpty()) {
                    // M001: Controller has NO mapped URL at all
                    String msg = "Controller " + summary.getClassName() + " (bean '" + summary.getBeanName()
                            + "') has NO mapped URLs (neither class-level nor method-level @RequestMapping path).";
                    String fp = M001 + "|" + ctxName + "|" + summary.getClassName();
                    issues.add(new ValidationIssue(
                            M001, "CONTROLLER_WITHOUT_URL", Severity.ERROR, ctxName,
                            msg, summary.getClassLocation(), Collections.<SourceLocation>emptyList(), fp));
                }

                // M004: Unmapped public methods
                for (EndpointModel.UnmappedPublicMethod um : summary.getUnmappedPublicMethods()) {
                    String msg = "Public method " + summary.getClassName() + "#" + um.getMethodName()
                            + " does not have @RequestMapping (possible forgotten URL mapping).";
                    String fp = M004 + "|" + ctxName + "|" + summary.getClassName() + "#" + um.getMethodName();
                    issues.add(new ValidationIssue(
                            M004, "UNMAPPED_PUBLIC_METHOD", Severity.WARN, ctxName,
                            msg, um.getLocation(), Collections.<SourceLocation>emptyList(), fp));
                }

                // M006: Malformed URL syntax
                for (EndpointModel.MalformedPathOccurrence bad : summary.getMalformedPaths()) {
                    String msg = bad.getReason() + " in " + summary.getClassName() + ".";
                    String fp = M006 + "|" + ctxName + "|" + bad.getLocation().getSymbol() + "|" + bad.getRawPath();
                    issues.add(new ValidationIssue(
                            M006, "MALFORMED_URL_PATTERN", Severity.WARN, ctxName,
                            msg, bad.getLocation(), Collections.<SourceLocation>emptyList(), fp));
                }
            }
        }

        // M005: Unscanned @Controller classes present in WEB-INF/classes (or scanned packages)
        checkUnscannedControllers(graph, bytecodeIndex, issues);

        return issues;
    }

    private void checkUnscannedControllers(ContextGraph graph, BytecodeIndex bytecodeIndex,
                                           List<ValidationIssue> issues) {
        boolean hasServlets = !graph.getServletContexts().isEmpty();
        Set<String> servletRegisteredControllers = new HashSet<String>();
        Set<String> rootRegisteredControllers = new HashSet<String>();

        for (ContextGraph.SpringContextModel servlet : graph.getServletContexts()) {
            for (ContextGraph.BeanRegistration bean : servlet.getControllerBeans()) {
                servletRegisteredControllers.add(bean.getClassName());
            }
        }
        if (graph.getRootContext() != null) {
            for (ContextGraph.BeanRegistration bean : graph.getRootContext().getControllerBeans()) {
                rootRegisteredControllers.add(bean.getClassName());
            }
        }

        for (ClassMetadata cls : bytecodeIndex.getScannedClasses()) {
            if (!cls.isConcreteCandidate()) {
                continue;
            }
            if (!bytecodeIndex.isControllerClass(cls, controllerAnnotations)) {
                continue;
            }
            String fqcn = cls.getClassName();
            if (hasServlets) {
                if (!servletRegisteredControllers.contains(fqcn)) {
                    String msg = rootRegisteredControllers.contains(fqcn)
                            ? "Controller class " + fqcn
                            + " is registered ONLY in Root context and NOT in any DispatcherServlet context "
                            + "(Spring 2.5 DefaultAnnotationHandlerMapping ignores ancestor contexts by default, causing 404)."
                            : "Controller class " + fqcn
                            + " is annotated with @Controller but was NOT matched by any <context:component-scan> "
                            + "(check base-package or exclude-filter configuration).";
                    String fp = M005 + "|" + fqcn;
                    issues.add(new ValidationIssue(
                            M005, "UNSCANNED_CONTROLLER", Severity.WARN, "global",
                            msg, cls.toLocation(), Collections.<SourceLocation>emptyList(), fp));
                }
            } else if (!rootRegisteredControllers.contains(fqcn)) {
                String msg = "Controller class " + fqcn
                        + " is annotated with @Controller but was NOT matched by any <context:component-scan> "
                        + "(check base-package or exclude-filter configuration).";
                String fp = M005 + "|" + fqcn;
                issues.add(new ValidationIssue(
                        M005, "UNSCANNED_CONTROLLER", Severity.WARN, "global",
                        msg, cls.toLocation(), Collections.<SourceLocation>emptyList(), fp));
            }
        }
    }
}
