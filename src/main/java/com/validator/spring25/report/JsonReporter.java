package com.validator.spring25.report;

import com.validator.spring25.model.Severity;
import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.rules.BaselineFilter;
import com.validator.spring25.rules.ValidationEngine;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class JsonReporter {

    public String format(ValidationEngine.ValidationResult result) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("{\n");
        sb.append("  \"target\": \"").append(esc(result.getInputDescription())).append("\",\n");
        sb.append("  \"summary\": {\n");
        sb.append("    \"contexts\": ").append(result.getContextCount()).append(",\n");
        sb.append("    \"scannedClasses\": ").append(result.getScannedClassCount()).append(",\n");
        sb.append("    \"controllers\": ").append(result.getControllerCount()).append(",\n");
        sb.append("    \"endpoints\": ").append(result.getEndpointCount()).append(",\n");
        sb.append("    \"errors\": ").append(result.countBySeverity(Severity.ERROR)).append(",\n");
        sb.append("    \"warnings\": ").append(result.countBySeverity(Severity.WARN)).append(",\n");
        sb.append("    \"suppressed\": ").append(result.getSuppressedCount()).append(",\n");
        sb.append("    \"elapsedMs\": ").append(result.getDurationMs()).append("\n");
        sb.append("  },\n");
        sb.append("  \"issues\": [\n");
        List<ValidationIssue> issues = result.getIssues();
        for (int i = 0; i < issues.size(); i++) {
            ValidationIssue issue = issues.get(i);
            sb.append("    {\n");
            sb.append("      \"ruleId\": \"").append(esc(issue.getRuleId())).append("\",\n");
            sb.append("      \"ruleName\": \"").append(esc(issue.getRuleName())).append("\",\n");
            sb.append("      \"severity\": \"").append(issue.getSeverity().name()).append("\",\n");
            sb.append("      \"context\": \"").append(esc(issue.getContextName())).append("\",\n");
            sb.append("      \"message\": \"").append(esc(issue.getMessage())).append("\",\n");
            sb.append("      \"location\": \"").append(esc(issue.getPrimaryLocation() != null ? issue.getPrimaryLocation().format() : "")).append("\",\n");
            sb.append("      \"relatedLocations\": [");
            List<SourceLocation> rels = issue.getRelatedLocations();
            for (int j = 0; j < rels.size(); j++) {
                if (j > 0) sb.append(", ");
                sb.append("\"").append(esc(rels.get(j).format())).append("\"");
            }
            sb.append("],\n");
            sb.append("      \"fingerprint\": \"").append(esc(issue.getFingerprint())).append("\"\n");
            sb.append("    }").append(i < issues.size() - 1 ? "," : "").append("\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }

    public void writeToFile(ValidationEngine.ValidationResult result, File outFile) throws IOException {
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(outFile), StandardCharsets.UTF_8)) {
            w.write(format(result));
        }
    }

    private static String esc(String s) {
        return BaselineFilter.escapeJson(s);
    }
}
