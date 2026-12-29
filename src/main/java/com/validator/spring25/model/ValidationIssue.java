package com.validator.spring25.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ValidationIssue {
    private final String ruleId;
    private final String ruleName;
    private final Severity severity;
    private final String contextName;
    private final String message;
    private final SourceLocation primaryLocation;
    private final List<SourceLocation> relatedLocations;
    private final String fingerprint;

    public ValidationIssue(String ruleId, String ruleName, Severity severity, String contextName,
                           String message, SourceLocation primaryLocation,
                           List<SourceLocation> relatedLocations, String fingerprint) {
        this.ruleId = ruleId;
        this.ruleName = ruleName;
        this.severity = severity;
        this.contextName = contextName;
        this.message = message;
        this.primaryLocation = primaryLocation;
        this.relatedLocations = relatedLocations == null
                ? Collections.<SourceLocation>emptyList()
                : Collections.unmodifiableList(new ArrayList<SourceLocation>(relatedLocations));
        this.fingerprint = fingerprint;
    }

    public ValidationIssue withSeverity(Severity newSeverity) {
        return new ValidationIssue(ruleId, ruleName, newSeverity, contextName, message,
                primaryLocation, relatedLocations, fingerprint);
    }

    public String getRuleId() {
        return ruleId;
    }

    public String getRuleName() {
        return ruleName;
    }

    public Severity getSeverity() {
        return severity;
    }

    public String getContextName() {
        return contextName;
    }

    public String getMessage() {
        return message;
    }

    public SourceLocation getPrimaryLocation() {
        return primaryLocation;
    }

    public List<SourceLocation> getRelatedLocations() {
        return relatedLocations;
    }

    public String getFingerprint() {
        return fingerprint;
    }
}
