package com.validator.spring25.report;

import com.validator.spring25.model.Severity;
import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.rules.ValidationEngine;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Generates a standard JUnit XML report for Jenkins / GitLab CI / Gradle build dashboards.
 */
public final class JUnitXmlReporter {

    public String format(ValidationEngine.ValidationResult result, boolean failOnWarn) {
        List<ValidationIssue> issues = result.getIssues();
        int failures = 0;
        for (ValidationIssue i : issues) {
            if (i.getSeverity() == Severity.ERROR || (failOnWarn && i.getSeverity() == Severity.WARN)) {
                failures++;
            }
        }
        int totalTests = Math.max(1, issues.size());
        StringBuilder sb = new StringBuilder(2048);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<testsuite name=\"Spring25StaticValidator\" tests=\"").append(totalTests)
                .append("\" failures=\"").append(failures)
                .append("\" errors=\"0\" time=\"").append(String.format("%.3f", result.getDurationMs() / 1000.0))
                .append("\">\n");

        if (issues.isEmpty()) {
            sb.append("  <testcase classname=\"Spring25StaticValidator\" name=\"allChecksPassed\"/>\n");
        } else {
            for (ValidationIssue issue : issues) {
                String className = "Spring25Validator." + issue.getRuleId() + "_" + issue.getRuleName();
                String testName = "[" + issue.getContextName() + "] "
                        + (issue.getPrimaryLocation() != null ? issue.getPrimaryLocation().format() : issue.getRuleId());
                sb.append("  <testcase classname=\"").append(escapeXml(className))
                        .append("\" name=\"").append(escapeXml(testName)).append("\">\n");

                boolean isFailure = issue.getSeverity() == Severity.ERROR
                        || (failOnWarn && issue.getSeverity() == Severity.WARN);
                StringBuilder details = new StringBuilder();
                details.append(issue.getMessage());
                if (issue.getPrimaryLocation() != null) {
                    details.append("\nAt: ").append(issue.getPrimaryLocation().format());
                }
                for (SourceLocation rel : issue.getRelatedLocations()) {
                    details.append("\nRelated: ").append(rel.format());
                }

                if (isFailure) {
                    sb.append("    <failure type=\"").append(escapeXml(issue.getRuleId() + ":" + issue.getRuleName()))
                            .append("\" message=\"").append(escapeXml(issue.getMessage())).append("\">")
                            .append(escapeXml(details.toString()))
                            .append("</failure>\n");
                } else {
                    sb.append("    <system-out>").append(escapeXml("[" + issue.getSeverity() + "] " + details))
                            .append("</system-out>\n");
                }
                sb.append("  </testcase>\n");
            }
        }
        sb.append("</testsuite>\n");
        return sb.toString();
    }

    public void writeToFile(ValidationEngine.ValidationResult result, File outFile, boolean failOnWarn) throws IOException {
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(outFile), StandardCharsets.UTF_8)) {
            w.write(format(result, failOnWarn));
        }
    }

    private static String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
