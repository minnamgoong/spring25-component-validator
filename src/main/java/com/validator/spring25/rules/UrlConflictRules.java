package com.validator.spring25.rules;

import com.validator.spring25.context.ContextGraph;
import com.validator.spring25.mapping.AntPathNormalizer;
import com.validator.spring25.mapping.EndpointModel;
import com.validator.spring25.model.Severity;
import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.model.ValidationIssue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * URL Conflict / Overlap Detection Rules (U001 ~ U005):
 * - U001: Cross-controller identical URL conflict (fatal in Spring 2.5 DefaultAnnotationHandlerMapping even if HTTP methods differ!)
 * - U002: Same-controller ambiguous URL mapping (overlapping HTTP methods & non-contradictory params)
 * - U003: Trailing slash or default suffix pattern collision (/users vs /users/, /users vs /users.json)
 * - U004: Structurally equivalent template pattern conflict (/users/{id} vs /users/{userId})
 * - U005: Cross-overlapping ambiguous Ant wildcard patterns (/api/* /detail vs /api/order/*)
 */
public final class UrlConflictRules {

    public static final String U001 = "U001";
    public static final String U002 = "U002";
    public static final String U003 = "U003";
    public static final String U004 = "U004";
    public static final String U005 = "U005";

    public enum MappingMode {
        SPRING_2_5_STRICT,
        SPRING_3_1_COMPAT
    }

    private final MappingMode mappingMode;
    private final boolean defaultUseTrailingSlashMatch;
    private final boolean defaultUseSuffixPattern;

    public UrlConflictRules(MappingMode mappingMode,
                            boolean defaultUseTrailingSlashMatch,
                            boolean defaultUseSuffixPattern) {
        this.mappingMode = mappingMode;
        this.defaultUseTrailingSlashMatch = defaultUseTrailingSlashMatch;
        this.defaultUseSuffixPattern = defaultUseSuffixPattern;
    }

    public List<ValidationIssue> evaluate(
            Map<ContextGraph.SpringContextModel, List<EndpointModel.ControllerMappingSummary>> summariesByContext) {

        List<ValidationIssue> issues = new ArrayList<ValidationIssue>();

        // 1. Per-DispatcherServlet checks (U001 ~ U005)
        for (Map.Entry<ContextGraph.SpringContextModel, List<EndpointModel.ControllerMappingSummary>> entry
                : summariesByContext.entrySet()) {
            ContextGraph.SpringContextModel ctx = entry.getKey();
            List<EndpointModel.EndpointMapping> allEndpoints = new ArrayList<EndpointModel.EndpointMapping>();
            for (EndpointModel.ControllerMappingSummary summary : entry.getValue()) {
                allEndpoints.addAll(summary.getEndpoints());
            }

            boolean useSuffix = ctx.getUseDefaultSuffixPattern() != null
                    ? ctx.getUseDefaultSuffixPattern().booleanValue()
                    : defaultUseSuffixPattern;

            evaluateWithinContext(ctx.getName(), allEndpoints, defaultUseTrailingSlashMatch, useSuffix, issues);
        }

        // 2. Cross-DispatcherServlet effective URL collision (when multiple DispatcherServlets share overlapping prefixes)
        if (summariesByContext.size() > 1) {
            checkCrossServletEffectiveUrls(summariesByContext, issues);
        }

        return issues;
    }

    private void evaluateWithinContext(String contextName,
                                       List<EndpointModel.EndpointMapping> endpoints,
                                       boolean trailingSlashMatch,
                                       boolean useSuffixPattern,
                                       List<ValidationIssue> issues) {

        Set<String> reportedExactCrossController = new HashSet<String>();
        Set<String> reportedPairs = new HashSet<String>();

        for (int i = 0; i < endpoints.size(); i++) {
            EndpointModel.EndpointMapping e1 = endpoints.get(i);
            for (int j = i + 1; j < endpoints.size(); j++) {
                EndpointModel.EndpointMapping e2 = endpoints.get(j);

                boolean sameBean = e1.getBeanName().equals(e2.getBeanName())
                        && e1.getOwnerClassName().equals(e2.getOwnerClassName());

                String p1 = e1.getNormalizedPath();
                String p2 = e2.getNormalizedPath();

                // Case 1: Exact normalized path match -> U001 (cross-controller) or U002 (same-controller)
                if (p1.equals(p2)) {
                    if (!sameBean) {
                        if (mappingMode == MappingMode.SPRING_2_5_STRICT
                                || (e1.httpMethodsOverlap(e2) && !e1.paramsAreMutuallyExclusive(e2))) {
                            // Deduplicate cross-controller exact conflict per (beanPair, path) so multiple methods on same bean don't spam
                            String pairKey = orderedPairKey(e1.getOwnerClassName(), e2.getOwnerClassName()) + "|" + p1;
                            if (reportedExactCrossController.add(pairKey)) {
                                String methodNote = (!e1.httpMethodsOverlap(e2) && mappingMode == MappingMode.SPRING_2_5_STRICT)
                                        ? " [Spring 2.5 DefaultAnnotationHandlerMapping rejects same URL across different controllers even when HTTP methods differ: "
                                        + e1.formatHttpMethods() + " vs " + e2.formatHttpMethods() + "]"
                                        : " [HTTP methods: " + e1.formatHttpMethods() + " vs " + e2.formatHttpMethods() + "]";
                                String msg = "URL '" + p1 + "' is mapped by two different controllers: "
                                        + e1.getOwnerClassName() + "#" + e1.getMethodName()
                                        + " and " + e2.getOwnerClassName() + "#" + e2.getMethodName() + "." + methodNote;
                                String fp = U001 + "|" + contextName + "|" + p1 + "|" + pairKey;
                                issues.add(new ValidationIssue(
                                        U001, "CROSS_CONTROLLER_URL_CONFLICT", Severity.ERROR, contextName,
                                        msg, e1.getLocation(), Collections.singletonList(e2.getLocation()), fp));
                            }
                        }
                    } else {
                        // Same controller: conflict only if HTTP methods overlap AND params do not contradict
                        if (e1.httpMethodsOverlap(e2) && !e1.paramsAreMutuallyExclusive(e2)) {
                            String msg = "Ambiguous mapping for URL '" + p1 + "' within controller "
                                    + e1.getOwnerClassName() + ": methods "
                                    + e1.getMethodName() + " [" + e1.formatHttpMethods()
                                    + (e1.getParams().isEmpty() ? "" : ", params=" + e1.getParams()) + "] and "
                                    + e2.getMethodName() + " [" + e2.formatHttpMethods()
                                    + (e2.getParams().isEmpty() ? "" : ", params=" + e2.getParams()) + "] overlap.";
                            String fp = U002 + "|" + contextName + "|" + e1.getOwnerClassName() + "|" + p1 + "|"
                                    + orderedPairKey(e1.getMethodName() + e1.getMethodDescriptor(),
                                    e2.getMethodName() + e2.getMethodDescriptor());
                            issues.add(new ValidationIssue(
                                    U002, "SAME_CONTROLLER_AMBIGUOUS_URL", Severity.ERROR, contextName,
                                    msg, e1.getLocation(), Collections.singletonList(e2.getLocation()), fp));
                        }
                    }
                    continue;
                }

                // For non-exact matches, check whether HTTP methods / params could actually collide
                boolean canDispatchCollide = (!sameBean && mappingMode == MappingMode.SPRING_2_5_STRICT)
                        || (e1.httpMethodsOverlap(e2) && !e1.paramsAreMutuallyExclusive(e2));
                if (!canDispatchCollide) {
                    continue;
                }

                // Case 2: Trailing slash or default suffix pattern conflict -> U003
                String s1 = AntPathNormalizer.stripTrailingSlash(p1);
                String s2 = AntPathNormalizer.stripTrailingSlash(p2);
                if (trailingSlashMatch && s1.equals(s2)) {
                    String key = "TS|" + orderedPairKey(e1.getOwnerClassName() + "#" + e1.getMethodName(),
                            e2.getOwnerClassName() + "#" + e2.getMethodName()) + "|" + s1;
                    if (reportedPairs.add(key)) {
                        String msg = "Trailing-slash URL collision between '" + p1 + "' and '" + p2 + "': "
                                + e1.getOwnerClassName() + "#" + e1.getMethodName() + " vs "
                                + e2.getOwnerClassName() + "#" + e2.getMethodName() + ".";
                        String fp = U003 + "|TS|" + contextName + "|" + s1 + "|" + key;
                        issues.add(new ValidationIssue(
                                U003, "TRAILING_SLASH_SUFFIX_CONFLICT", Severity.WARN, contextName,
                                msg, e1.getLocation(), Collections.singletonList(e2.getLocation()), fp));
                    }
                    continue;
                }

                if (useSuffixPattern && isSuffixPatternCollision(p1, p2)) {
                    String key = "SFX|" + orderedPairKey(e1.getOwnerClassName() + "#" + e1.getMethodName(),
                            e2.getOwnerClassName() + "#" + e2.getMethodName()) + "|" + orderedPairKey(p1, p2);
                    if (reportedPairs.add(key)) {
                        String msg = "Spring 2.5 default suffix pattern (.*) collision between '" + p1 + "' and '" + p2 + "': "
                                + e1.getOwnerClassName() + "#" + e1.getMethodName() + " vs "
                                + e2.getOwnerClassName() + "#" + e2.getMethodName()
                                + " (set useDefaultSuffixPattern=false or make paths distinct).";
                        String fp = U003 + "|SFX|" + contextName + "|" + orderedPairKey(p1, p2);
                        issues.add(new ValidationIssue(
                                U003, "TRAILING_SLASH_SUFFIX_CONFLICT", Severity.WARN, contextName,
                                msg, e1.getLocation(), Collections.singletonList(e2.getLocation()), fp));
                    }
                    continue;
                }

                // Case 3: Structurally equivalent template patterns (/users/{id} vs /users/{userId}) -> U004
                String c1 = AntPathNormalizer.canonicalizeTemplate(s1);
                String c2 = AntPathNormalizer.canonicalizeTemplate(s2);
                if (c1.equals(c2)) {
                    String key = "TPL|" + orderedPairKey(e1.getOwnerClassName() + "#" + e1.getMethodName(),
                            e2.getOwnerClassName() + "#" + e2.getMethodName()) + "|" + c1;
                    if (reportedPairs.add(key)) {
                        String msg = "Structurally identical URL template conflict between '" + p1 + "' and '" + p2
                                + "' (canonical '" + c1 + "'): "
                                + e1.getOwnerClassName() + "#" + e1.getMethodName() + " vs "
                                + e2.getOwnerClassName() + "#" + e2.getMethodName() + ".";
                        String fp = U004 + "|" + contextName + "|" + c1 + "|" + key;
                        issues.add(new ValidationIssue(
                                U004, "PATTERN_EQUIVALENT_CONFLICT", Severity.ERROR, contextName,
                                msg, e1.getLocation(), Collections.singletonList(e2.getLocation()), fp));
                    }
                    continue;
                }

                // Case 4: Ambiguous cross-overlapping Ant wildcards (/api/*/detail vs /api/order/*) -> U005
                if (AntPathNormalizer.areAmbiguousWildcardPatterns(s1, s2)) {
                    String key = "ANT|" + orderedPairKey(e1.getOwnerClassName() + "#" + e1.getMethodName(),
                            e2.getOwnerClassName() + "#" + e2.getMethodName()) + "|" + orderedPairKey(s1, s2);
                    if (reportedPairs.add(key)) {
                        String msg = "Ambiguous overlapping Ant wildcard URL patterns '" + p1 + "' and '" + p2 + "': "
                                + e1.getOwnerClassName() + "#" + e1.getMethodName() + " vs "
                                + e2.getOwnerClassName() + "#" + e2.getMethodName() + ".";
                        String fp = U005 + "|" + contextName + "|" + orderedPairKey(s1, s2) + "|" + key;
                        issues.add(new ValidationIssue(
                                U005, "ANT_WILDCARD_AMBIGUITY", Severity.WARN, contextName,
                                msg, e1.getLocation(), Collections.singletonList(e2.getLocation()), fp));
                    }
                }
            }
        }
    }

    /**
     * In Spring 2.5 DefaultAnnotationHandlerMapping (useDefaultSuffixPattern = true),
     * registering "/users" automatically registers "/users.*".
     * Thus "/users" collides with "/users.json" or "/users.do" (when one has no extension and the other has one).
     */
    private boolean isSuffixPatternCollision(String p1, String p2) {
        if (p1.endsWith("/") || p2.endsWith("/")) {
            return false;
        }
        boolean ext1 = AntPathNormalizer.hasExtension(p1);
        boolean ext2 = AntPathNormalizer.hasExtension(p2);
        if (ext1 == ext2) {
            return false;
        }
        String withoutExt = ext1 ? AntPathNormalizer.stripExtension(p1) : AntPathNormalizer.stripExtension(p2);
        String plain = ext1 ? p2 : p1;
        return !AntPathNormalizer.hasWildcard(plain) && plain.equals(withoutExt);
    }

    private void checkCrossServletEffectiveUrls(
            Map<ContextGraph.SpringContextModel, List<EndpointModel.ControllerMappingSummary>> summariesByContext,
            List<ValidationIssue> issues) {
        Map<String, List<EndpointModel.EndpointMapping>> byFullPath = new LinkedHashMap<String, List<EndpointModel.EndpointMapping>>();
        for (List<EndpointModel.ControllerMappingSummary> summaries : summariesByContext.values()) {
            for (EndpointModel.ControllerMappingSummary summary : summaries) {
                for (EndpointModel.EndpointMapping ep : summary.getEndpoints()) {
                    for (String fp : ep.getFullPathsWithServletPrefix()) {
                        String norm = AntPathNormalizer.stripTrailingSlash(fp);
                        List<EndpointModel.EndpointMapping> list = byFullPath.get(norm);
                        if (list == null) {
                            list = new ArrayList<EndpointModel.EndpointMapping>();
                            byFullPath.put(norm, list);
                        }
                        list.add(ep);
                    }
                }
            }
        }

        Set<String> reported = new HashSet<String>();
        for (Map.Entry<String, List<EndpointModel.EndpointMapping>> entry : byFullPath.entrySet()) {
            String fullPath = entry.getKey();
            List<EndpointModel.EndpointMapping> eps = entry.getValue();
            if (eps.size() < 2) {
                continue;
            }
            for (int i = 0; i < eps.size(); i++) {
                EndpointModel.EndpointMapping e1 = eps.get(i);
                for (int j = i + 1; j < eps.size(); j++) {
                    EndpointModel.EndpointMapping e2 = eps.get(j);
                    if (e1.getServletName().equals(e2.getServletName())) {
                        continue; // Already evaluated inside same servlet
                    }
                    String key = orderedPairKey(e1.getServletName() + ":" + e1.getOwnerClassName(),
                            e2.getServletName() + ":" + e2.getOwnerClassName()) + "|" + fullPath;
                    if (reported.add(key)) {
                        String msg = "Effective URL '" + fullPath + "' overlaps across different DispatcherServlets: ["
                                + e1.getServletName() + "] " + e1.getOwnerClassName() + "#" + e1.getMethodName()
                                + " and [" + e2.getServletName() + "] " + e2.getOwnerClassName() + "#" + e2.getMethodName() + ".";
                        String fp = U001 + "|CROSS_SERVLET|" + fullPath + "|" + key;
                        issues.add(new ValidationIssue(
                                U001, "CROSS_CONTROLLER_URL_CONFLICT", Severity.WARN,
                                e1.getServletName() + "/" + e2.getServletName(),
                                msg, e1.getLocation(), Collections.singletonList(e2.getLocation()), fp));
                    }
                }
            }
        }
    }

    private static String orderedPairKey(String a, String b) {
        return a.compareTo(b) <= 0 ? (a + "<>" + b) : (b + "<>" + a);
    }
}
