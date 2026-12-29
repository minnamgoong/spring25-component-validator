package com.validator.spring25.report;

import com.validator.spring25.model.Severity;
import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.model.ValidationIssue;
import com.validator.spring25.rules.ValidationEngine;

import java.io.PrintStream;

public final class ConsoleReporter {

    private static final String RESET = "\u001B[0m";
    private static final String RED = "\u001B[31m";
    private static final String YELLOW = "\u001B[33m";
    private static final String GREEN = "\u001B[32m";
    private static final String CYAN = "\u001B[36m";
    private static final String BOLD = "\u001B[1m";

    private final boolean color;
    private final boolean verbose;

    public ConsoleReporter(boolean color, boolean verbose) {
        this.color = color;
        this.verbose = verbose;
    }

    public void print(ValidationEngine.ValidationResult result, PrintStream out) {
        out.println(style(BOLD + CYAN, "=== Spring 2.5 Static Validator ==="));
        out.println("Target      : " + result.getInputDescription());
        out.println("Summary     : contexts=" + result.getContextCount()
                + ", classes=" + result.getScannedClassCount()
                + ", controllers=" + result.getControllerCount()
                + ", endpoints=" + result.getEndpointCount()
                + ", elapsed=" + result.getDurationMs() + "ms");

        if (verbose && !result.getDiagnostics().isEmpty()) {
            out.println();
            out.println(style(CYAN, "[Diagnostics]"));
            for (String d : result.getDiagnostics()) {
                out.println("  - " + d);
            }
        } else {
            // Always surface critical configuration diagnostics (missing XMLs) even without --verbose
            boolean printedHeader = false;
            for (String d : result.getDiagnostics()) {
                if (d.contains("missing XMLs:")) {
                    if (!printedHeader) {
                        out.println();
                        out.println(style(YELLOW, "[Config Warnings]"));
                        printedHeader = true;
                    }
                    out.println("  - " + d);
                }
            }
        }

        out.println();
        if (result.getIssues().isEmpty()) {
            String msg = "PASS: No validation issues found.";
            if (result.getSuppressedCount() > 0) {
                msg += " (" + result.getSuppressedCount() + " baseline issue(s) suppressed)";
            }
            out.println(style(BOLD + GREEN, msg));
            return;
        }

        for (ValidationIssue issue : result.getIssues()) {
            String sevColor = issue.getSeverity() == Severity.ERROR ? (BOLD + RED)
                    : (issue.getSeverity() == Severity.WARN ? YELLOW : CYAN);
            out.println(style(sevColor, "[" + issue.getSeverity() + "]")
                    + " " + style(BOLD, issue.getRuleId())
                    + " (" + issue.getRuleName() + ")"
                    + " [context=" + issue.getContextName() + "]");
            out.println("  Message : " + issue.getMessage());
            if (issue.getPrimaryLocation() != null) {
                out.println("  At      : " + issue.getPrimaryLocation().format());
            }
            for (SourceLocation rel : issue.getRelatedLocations()) {
                out.println("  Related : " + rel.format());
            }
            out.println();
        }

        int errors = result.countBySeverity(Severity.ERROR);
        int warns = result.countBySeverity(Severity.WARN);
        int infos = result.countBySeverity(Severity.INFO);
        String statusLine = (errors > 0 ? "FAIL" : "DONE")
                + ": " + errors + " error(s), " + warns + " warning(s)"
                + (infos > 0 ? ", " + infos + " info(s)" : "")
                + (result.getSuppressedCount() > 0 ? ", " + result.getSuppressedCount() + " suppressed" : "");
        out.println(style(errors > 0 ? (BOLD + RED) : (warns > 0 ? (BOLD + YELLOW) : (BOLD + GREEN)), statusLine));
    }

    private String style(String ansi, String text) {
        return color ? (ansi + text + RESET) : text;
    }
}
