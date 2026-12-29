package com.validator.spring25.config;

import com.validator.spring25.bytecode.BytecodeIndex;
import com.validator.spring25.model.Severity;
import com.validator.spring25.rules.UrlConflictRules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Configuration model for Spring 2.5 Static Validator.
 */
public final class ValidatorConfig {

    private UrlConflictRules.MappingMode mappingMode = UrlConflictRules.MappingMode.SPRING_2_5_STRICT;
    private boolean useTrailingSlashMatch = true;
    private boolean useDefaultSuffixPattern = true;
    private boolean useFqcnBeanName = false;
    private boolean scanLibJars = true;

    private final Set<String> controllerAnnotations = new LinkedHashSet<String>();
    private final Set<String> mappingAnnotations = new LinkedHashSet<String>();
    private final List<String> includeLibJars = new ArrayList<String>();
    private final List<String> excludeLibJars = new ArrayList<String>();
    private final List<String> ignoreMethods = new ArrayList<String>();
    private final List<String> overrideBasePackages = new ArrayList<String>();
    private final Map<String, Severity> ruleSeverities = new LinkedHashMap<String, Severity>();
    private final Map<String, String> properties = new LinkedHashMap<String, String>();
    private String baselinePath;

    public ValidatorConfig() {
        controllerAnnotations.add(BytecodeIndex.SPRING_CONTROLLER);
        mappingAnnotations.add(BytecodeIndex.SPRING_REQUEST_MAPPING);
    }

    public UrlConflictRules.MappingMode getMappingMode() {
        return mappingMode;
    }

    public void setMappingMode(UrlConflictRules.MappingMode mappingMode) {
        if (mappingMode != null) {
            this.mappingMode = mappingMode;
        }
    }

    public boolean isUseTrailingSlashMatch() {
        return useTrailingSlashMatch;
    }

    public void setUseTrailingSlashMatch(boolean useTrailingSlashMatch) {
        this.useTrailingSlashMatch = useTrailingSlashMatch;
    }

    public boolean isUseDefaultSuffixPattern() {
        return useDefaultSuffixPattern;
    }

    public void setUseDefaultSuffixPattern(boolean useDefaultSuffixPattern) {
        this.useDefaultSuffixPattern = useDefaultSuffixPattern;
    }

    public boolean isUseFqcnBeanName() {
        return useFqcnBeanName;
    }

    public void setUseFqcnBeanName(boolean useFqcnBeanName) {
        this.useFqcnBeanName = useFqcnBeanName;
    }

    public boolean isScanLibJars() {
        return scanLibJars;
    }

    public void setScanLibJars(boolean scanLibJars) {
        this.scanLibJars = scanLibJars;
    }

    public Set<String> getControllerAnnotations() {
        return Collections.unmodifiableSet(controllerAnnotations);
    }

    public void addControllerAnnotation(String fqcn) {
        if (fqcn != null && !fqcn.trim().isEmpty()) {
            controllerAnnotations.add(fqcn.trim());
        }
    }

    public void setControllerAnnotations(List<String> list) {
        if (list != null && !list.isEmpty()) {
            controllerAnnotations.clear();
            for (String s : list) {
                addControllerAnnotation(s);
            }
        }
    }

    public Set<String> getMappingAnnotations() {
        return Collections.unmodifiableSet(mappingAnnotations);
    }

    public void addMappingAnnotation(String fqcn) {
        if (fqcn != null && !fqcn.trim().isEmpty()) {
            mappingAnnotations.add(fqcn.trim());
        }
    }

    public void setMappingAnnotations(List<String> list) {
        if (list != null && !list.isEmpty()) {
            mappingAnnotations.clear();
            for (String s : list) {
                addMappingAnnotation(s);
            }
        }
    }

    public List<String> getIncludeLibJars() {
        return Collections.unmodifiableList(includeLibJars);
    }

    public void addIncludeLibJar(String pattern) {
        if (pattern != null && !pattern.trim().isEmpty()) {
            includeLibJars.add(pattern.trim());
        }
    }

    public List<String> getExcludeLibJars() {
        return Collections.unmodifiableList(excludeLibJars);
    }

    public void addExcludeLibJar(String pattern) {
        if (pattern != null && !pattern.trim().isEmpty()) {
            excludeLibJars.add(pattern.trim());
        }
    }

    public List<String> getIgnoreMethods() {
        return Collections.unmodifiableList(ignoreMethods);
    }

    public void addIgnoreMethod(String pattern) {
        if (pattern != null && !pattern.trim().isEmpty()) {
            ignoreMethods.add(pattern.trim());
        }
    }

    public List<String> getOverrideBasePackages() {
        return Collections.unmodifiableList(overrideBasePackages);
    }

    public void addOverrideBasePackage(String pkg) {
        if (pkg != null && !pkg.trim().isEmpty()) {
            overrideBasePackages.add(pkg.trim());
        }
    }

    public Severity getRuleSeverity(String ruleId) {
        return ruleSeverities.get(ruleId);
    }

    public void setRuleSeverity(String ruleId, Severity severity) {
        if (ruleId != null && severity != null) {
            ruleSeverities.put(ruleId.trim().toUpperCase(), severity);
        }
    }

    public Map<String, String> getProperties() {
        return Collections.unmodifiableMap(properties);
    }

    public void putProperty(String key, String value) {
        if (key != null && value != null) {
            properties.put(key.trim(), value);
        }
    }

    public String getBaselinePath() {
        return baselinePath;
    }

    public void setBaselinePath(String baselinePath) {
        this.baselinePath = baselinePath;
    }
}
