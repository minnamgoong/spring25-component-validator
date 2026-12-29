package com.validator.spring25.rules;

import com.validator.spring25.bytecode.BytecodeIndex;
import com.validator.spring25.config.ValidatorConfig;
import com.validator.spring25.context.AntPathMatcher;
import com.validator.spring25.context.ComponentScanEvaluator;
import com.validator.spring25.context.ContextGraph;
import com.validator.spring25.context.SpringXmlParser;
import com.validator.spring25.context.WebXmlParser;
import com.validator.spring25.mapping.EndpointExtractor;
import com.validator.spring25.mapping.EndpointModel;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.vfs.InputArchive;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * End-to-end validation orchestrator running all 6 pipeline stages:
 * Archive -> XML Topology -> Bytecode Index -> ComponentScan -> Endpoint Extraction -> Rules & Baseline.
 */
public final class ValidationEngine {

    public static final class ValidationResult {
        private final String inputDescription;
        private final long durationMs;
        private final int scannedClassCount;
        private final int contextCount;
        private final int controllerCount;
        private final int endpointCount;
        private final int suppressedCount;
        private final List<String> diagnostics;
        private final List<ValidationIssue> issues;
        private final List<ValidationIssue> allRawIssues;

        public ValidationResult(String inputDescription, long durationMs, int scannedClassCount,
                                int contextCount, int controllerCount, int endpointCount,
                                int suppressedCount, List<String> diagnostics,
                                List<ValidationIssue> issues, List<ValidationIssue> allRawIssues) {
            this.inputDescription = inputDescription;
            this.durationMs = durationMs;
            this.scannedClassCount = scannedClassCount;
            this.contextCount = contextCount;
            this.controllerCount = controllerCount;
            this.endpointCount = endpointCount;
            this.suppressedCount = suppressedCount;
            this.diagnostics = Collections.unmodifiableList(diagnostics);
            this.issues = Collections.unmodifiableList(issues);
            this.allRawIssues = Collections.unmodifiableList(allRawIssues);
        }

        public String getInputDescription() { return inputDescription; }
        public long getDurationMs() { return durationMs; }
        public int getScannedClassCount() { return scannedClassCount; }
        public int getContextCount() { return contextCount; }
        public int getControllerCount() { return controllerCount; }
        public int getEndpointCount() { return endpointCount; }
        public int getSuppressedCount() { return suppressedCount; }
        public List<String> getDiagnostics() { return diagnostics; }
        public List<ValidationIssue> getIssues() { return issues; }
        public List<ValidationIssue> getAllRawIssues() { return allRawIssues; }

        public int countBySeverity(Severity severity) {
            int c = 0;
            for (ValidationIssue issue : issues) {
                if (issue.getSeverity() == severity) {
                    c++;
                }
            }
            return c;
        }

        public boolean hasErrors() {
            return countBySeverity(Severity.ERROR) > 0;
        }

        public boolean hasWarnings() {
            return countBySeverity(Severity.WARN) > 0;
        }
    }

    private final ValidatorConfig config;
    private final BaselineFilter baselineFilter;

    public ValidationEngine(ValidatorConfig config, BaselineFilter baselineFilter) {
        this.config = config;
        this.baselineFilter = baselineFilter == null ? BaselineFilter.empty() : baselineFilter;
    }

    public ValidationResult validate(InputArchive archive) throws IOException {
        long start = System.currentTimeMillis();
        List<String> diagnostics = new ArrayList<String>();

        Predicate<String> jarFilter = buildJarFilter();

        // Stage 1: Parse web.xml and Spring XMLs to discover component-scan base-packages
        WebXmlParser webXmlParser = new WebXmlParser();
        WebXmlParser.WebXmlTopology topology = webXmlParser.parse(archive);
        SpringXmlParser springXmlParser = new SpringXmlParser(archive, config.getProperties(), jarFilter);

        SpringXmlParser.ParsedXmlContext parsedRoot = null;
        Map<WebXmlParser.ServletConfig, SpringXmlParser.ParsedXmlContext> parsedServlets =
                new LinkedHashMap<WebXmlParser.ServletConfig, SpringXmlParser.ParsedXmlContext>();
        Set<String> allBasePackages = new LinkedHashSet<String>();
        boolean standaloneMode = false;

        if (!config.getOverrideBasePackages().isEmpty()) {
            allBasePackages.addAll(config.getOverrideBasePackages());
        }

        if (topology.isWebXmlFound() && (!topology.getServlets().isEmpty() || topology.hasRootContext())) {
            if (topology.hasRootContext()) {
                parsedRoot = springXmlParser.parseContextLocations(topology.getRootConfigLocations());
                collectBasePackages(parsedRoot, allBasePackages);
                diagnostics.add("Root context XMLs loaded: " + parsedRoot.getLoadedXmlFiles());
                if (!parsedRoot.getMissingLocations().isEmpty()) {
                    diagnostics.add("Root context missing XMLs: " + parsedRoot.getMissingLocations());
                }
            }
            for (WebXmlParser.ServletConfig servlet : topology.getServlets()) {
                SpringXmlParser.ParsedXmlContext parsed = springXmlParser.parseContextLocations(servlet.getConfigLocations());
                parsedServlets.put(servlet, parsed);
                collectBasePackages(parsed, allBasePackages);
                diagnostics.add("DispatcherServlet [" + servlet.getServletName() + "] url-patterns="
                        + servlet.getUrlPatterns() + ", XMLs=" + parsed.getLoadedXmlFiles());
                if (!parsed.getMissingLocations().isEmpty()) {
                    diagnostics.add("DispatcherServlet [" + servlet.getServletName() + "] missing XMLs: "
                            + parsed.getMissingLocations());
                }
            }
        } else {
            // Standalone / XML-less mode: scan classes directly using --base-package (or all classes in WEB-INF/classes)
            standaloneMode = true;
            diagnostics.add("No DispatcherServlet / web.xml found (or standalone mode); scanning classes directly.");
        }

        // Stage 2: Index bytecode once (WEB-INF/classes broadly for M005 + WEB-INF/lib filtered by base-package)
        BytecodeIndex bytecodeIndex = new BytecodeIndex(archive);
        if (!standaloneMode && !allBasePackages.isEmpty()) {
            bytecodeIndex.indexPackages(Collections.<String>emptyList(), allBasePackages, config.isScanLibJars(), jarFilter);
        } else {
            bytecodeIndex.indexPackages(allBasePackages, allBasePackages, config.isScanLibJars(), jarFilter);
        }

        // Stage 3: Build ContextGraph by evaluating component-scan rules
        ComponentScanEvaluator scanEvaluator = new ComponentScanEvaluator(
                bytecodeIndex, config.getControllerAnnotations(), config.isUseFqcnBeanName());

        ContextGraph.SpringContextModel rootModel = null;
        List<ContextGraph.SpringContextModel> servletModels = new ArrayList<ContextGraph.SpringContextModel>();

        if (standaloneMode) {
            SpringXmlParser.ComponentScanConfig virtualScan = new SpringXmlParser.ComponentScanConfig(
                    new ArrayList<String>(allBasePackages),
                    true,
                    null,
                    Collections.<SpringXmlParser.FilterConfig>emptyList(),
                    Collections.<SpringXmlParser.FilterConfig>emptyList(),
                    SourceLocation.forXml("standalone", -1, "virtual component-scan"));
            List<ContextGraph.BeanRegistration> beans = scanEvaluator.evaluate(
                    Collections.singletonList(virtualScan), Collections.<SpringXmlParser.ExplicitBeanConfig>emptyList());
            servletModels.add(new ContextGraph.SpringContextModel(
                    "default", false, Collections.<String>emptyList(),
                    Collections.<String>emptyList(), Collections.<String>emptyList(),
                    Collections.singletonList(virtualScan), beans, null, null));
        } else {
            if (parsedRoot != null) {
                List<ContextGraph.BeanRegistration> rootBeans = scanEvaluator.evaluate(
                        parsedRoot.getComponentScans(), parsedRoot.getExplicitBeans());
                rootModel = new ContextGraph.SpringContextModel(
                        "root", true, Collections.<String>emptyList(),
                        parsedRoot.getLoadedXmlFiles(), parsedRoot.getMissingLocations(),
                        parsedRoot.getComponentScans(), rootBeans,
                        parsedRoot.getUseDefaultSuffixPattern(), parsedRoot.getAlwaysUseFullPath());
            }
            for (Map.Entry<WebXmlParser.ServletConfig, SpringXmlParser.ParsedXmlContext> entry : parsedServlets.entrySet()) {
                WebXmlParser.ServletConfig sc = entry.getKey();
                SpringXmlParser.ParsedXmlContext parsed = entry.getValue();
                List<ContextGraph.BeanRegistration> servletBeans = scanEvaluator.evaluate(
                        parsed.getComponentScans(), parsed.getExplicitBeans());
                servletModels.add(new ContextGraph.SpringContextModel(
                        sc.getServletName(), false, sc.getUrlPatterns(),
                        parsed.getLoadedXmlFiles(), parsed.getMissingLocations(),
                        parsed.getComponentScans(), servletBeans,
                        parsed.getUseDefaultSuffixPattern(), parsed.getAlwaysUseFullPath()));
            }
        }

        ContextGraph contextGraph = new ContextGraph(rootModel, servletModels);

        // Stage 4: Extract Endpoints for every DispatcherServlet context (and Root if no servlet contexts exist)
        EndpointExtractor extractor = new EndpointExtractor(
                bytecodeIndex, config.getMappingAnnotations(), config.getIgnoreMethods());
        Map<ContextGraph.SpringContextModel, List<EndpointModel.ControllerMappingSummary>> summariesByContext =
                new LinkedHashMap<ContextGraph.SpringContextModel, List<EndpointModel.ControllerMappingSummary>>();

        int controllerCount = 0;
        int endpointCount = 0;
        List<ContextGraph.SpringContextModel> endpointTargets = servletModels.isEmpty() && rootModel != null
                ? Collections.singletonList(rootModel)
                : servletModels;

        for (ContextGraph.SpringContextModel ctx : endpointTargets) {
            List<EndpointModel.ControllerMappingSummary> summaries = extractor.extractForContext(ctx);
            summariesByContext.put(ctx, summaries);
            controllerCount += summaries.size();
            for (EndpointModel.ControllerMappingSummary s : summaries) {
                endpointCount += s.getEndpoints().size();
            }
        }

        // Stage 5: Execute Rule Engine
        List<ValidationIssue> rawIssues = new ArrayList<ValidationIssue>();
        rawIssues.addAll(new BeanDuplicationRules().evaluate(contextGraph, bytecodeIndex));
        rawIssues.addAll(new UrlConflictRules(
                config.getMappingMode(),
                config.isUseTrailingSlashMatch(),
                config.isUseDefaultSuffixPattern()).evaluate(summariesByContext));
        rawIssues.addAll(new MissingUrlRules(config.getControllerAnnotations())
                .evaluate(contextGraph, bytecodeIndex, summariesByContext));

        // Apply severity overrides & baseline suppression
        List<ValidationIssue> activeIssues = new ArrayList<ValidationIssue>();
        List<ValidationIssue> configuredRawIssues = new ArrayList<ValidationIssue>();
        int suppressedCount = 0;

        for (ValidationIssue issue : rawIssues) {
            Severity override = config.getRuleSeverity(issue.getRuleId());
            Severity effective = override != null ? override : issue.getSeverity();
            if (effective == Severity.OFF) {
                continue;
            }
            ValidationIssue adjusted = (effective == issue.getSeverity()) ? issue : issue.withSeverity(effective);
            configuredRawIssues.add(adjusted);
            if (baselineFilter.isSuppressed(adjusted)) {
                suppressedCount++;
            } else {
                activeIssues.add(adjusted);
            }
        }

        sortIssues(activeIssues);
        sortIssues(configuredRawIssues);

        long durationMs = System.currentTimeMillis() - start;
        return new ValidationResult(
                archive.getDescription(),
                durationMs,
                bytecodeIndex.getScannedClasses().size(),
                contextGraph.getAllContexts().size(),
                controllerCount,
                endpointCount,
                suppressedCount,
                diagnostics,
                activeIssues,
                configuredRawIssues);
    }

    private void collectBasePackages(SpringXmlParser.ParsedXmlContext parsed, Set<String> target) {
        for (SpringXmlParser.ComponentScanConfig scan : parsed.getComponentScans()) {
            target.addAll(scan.getBasePackages());
        }
    }

    private Predicate<String> buildJarFilter() {
        final List<String> includes = config.getIncludeLibJars();
        final List<String> excludes = config.getExcludeLibJars();
        final AntPathMatcher matcher = new AntPathMatcher();
        return new Predicate<String>() {
            @Override
            public boolean test(String jarName) {
                for (String ex : excludes) {
                    if (matcher.match(ex, jarName)) {
                        return false;
                    }
                }
                if (includes.isEmpty()) {
                    return true;
                }
                for (String inc : includes) {
                    if (matcher.match(inc, jarName)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }

    private static void sortIssues(List<ValidationIssue> issues) {
        Collections.sort(issues, new Comparator<ValidationIssue>() {
            @Override
            public int compare(ValidationIssue a, ValidationIssue b) {
                int sev = Integer.compare(b.getSeverity().getLevel(), a.getSeverity().getLevel());
                if (sev != 0) return sev;
                int rule = a.getRuleId().compareTo(b.getRuleId());
                if (rule != 0) return rule;
                int ctx = a.getContextName().compareTo(b.getContextName());
                if (ctx != 0) return ctx;
                return a.getFingerprint().compareTo(b.getFingerprint());
            }
        });
    }
}
