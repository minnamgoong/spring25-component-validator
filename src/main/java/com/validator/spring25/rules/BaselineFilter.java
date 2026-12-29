package com.validator.spring25.rules;

import com.validator.spring25.model.ValidationIssue;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loads and saves a JSON baseline file of known legacy issue fingerprints so CI can
 * suppress pre-existing issues and block only newly introduced violations.
 */
public final class BaselineFilter {

    private static final Pattern JSON_STRING = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");

    private final Set<String> suppressedFingerprints;

    public BaselineFilter(Set<String> suppressedFingerprints) {
        this.suppressedFingerprints = suppressedFingerprints == null
                ? Collections.<String>emptySet()
                : new LinkedHashSet<String>(suppressedFingerprints);
    }

    public static BaselineFilter empty() {
        return new BaselineFilter(Collections.<String>emptySet());
    }

    public static BaselineFilter load(File file) throws IOException {
        if (file == null || !file.isFile()) {
            return empty();
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        String content = sb.toString();
        Set<String> fps = new LinkedHashSet<String>();
        int arrayStart = content.indexOf('[');
        int arrayEnd = content.lastIndexOf(']');
        if (arrayStart >= 0 && arrayEnd > arrayStart) {
            String arrayBody = content.substring(arrayStart + 1, arrayEnd);
            Matcher m = JSON_STRING.matcher(arrayBody);
            while (m.find()) {
                fps.add(unescapeJson(m.group(1)));
            }
        }
        return new BaselineFilter(fps);
    }

    public static void write(File file, List<ValidationIssue> issues) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        Set<String> fps = new LinkedHashSet<String>();
        for (ValidationIssue issue : issues) {
            fps.add(issue.getFingerprint());
        }
        List<String> sorted = new ArrayList<String>(fps);
        Collections.sort(sorted);

        try (Writer w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            w.write("{\n");
            w.write("  \"version\": 1,\n");
            w.write("  \"suppressedFingerprints\": [\n");
            for (int i = 0; i < sorted.size(); i++) {
                w.write("    \"");
                w.write(escapeJson(sorted.get(i)));
                w.write("\"");
                if (i < sorted.size() - 1) {
                    w.write(",");
                }
                w.write("\n");
            }
            w.write("  ]\n");
            w.write("}\n");
        }
    }

    public boolean isSuppressed(ValidationIssue issue) {
        return suppressedFingerprints.contains(issue.getFingerprint());
    }

    public int size() {
        return suppressedFingerprints.size();
    }

    public static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.toString();
    }

    private static String unescapeJson(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char next = s.charAt(++i);
                switch (next) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            String hex = s.substring(i + 1, i + 5);
                            try {
                                sb.append((char) Integer.parseInt(hex, 16));
                                i += 4;
                                break;
                            } catch (NumberFormatException ignored) {
                                // fall through
                            }
                        }
                        sb.append('u');
                        break;
                    default: sb.append(next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
