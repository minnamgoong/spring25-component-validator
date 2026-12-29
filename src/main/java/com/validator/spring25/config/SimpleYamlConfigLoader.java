package com.validator.spring25.config;

import com.validator.spring25.model.Severity;
import com.validator.spring25.rules.UrlConflictRules;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Zero-dependency loader for validator.yml (clean nested YAML subset) or validator.properties.
 */
public final class SimpleYamlConfigLoader {

    private SimpleYamlConfigLoader() {
    }

    public static ValidatorConfig load(File file) throws IOException {
        ValidatorConfig config = new ValidatorConfig();
        if (file == null) {
            return config;
        }
        if (!file.isFile()) {
            throw new IOException("Config file does not exist: " + file.getAbsolutePath());
        }
        String lower = file.getName().toLowerCase();
        if (lower.endsWith(".properties")) {
            loadPropertiesFile(file, config);
        } else {
            loadYamlFile(file, config);
        }
        return config;
    }

    private static void loadPropertiesFile(File file, ValidatorConfig config) throws IOException {
        Properties props = new Properties();
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            props.load(r);
        }
        for (String key : props.stringPropertyNames()) {
            String val = props.getProperty(key).trim();
            applyKeyValue(config, key.trim(), val);
        }
    }

    private static void loadYamlFile(File file, ValidatorConfig config) throws IOException {
        String currentSection = "";
        String currentListKey = null;
        List<String> currentList = null;

        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String rawLine;
            while ((rawLine = br.readLine()) != null) {
                String line = stripComment(rawLine);
                if (line.trim().isEmpty()) {
                    continue;
                }
                int indent = countLeadingSpaces(line);
                String trimmed = line.trim();

                if (trimmed.startsWith("- ")) {
                    if (currentList != null) {
                        currentList.add(unquote(trimmed.substring(2).trim()));
                    }
                    continue;
                }

                // Flush previous list when leaving list items
                if (currentListKey != null && currentList != null) {
                    applyList(config, currentListKey, currentList);
                    currentListKey = null;
                    currentList = null;
                }

                int colon = trimmed.indexOf(':');
                if (colon <= 0) {
                    continue;
                }
                String key = trimmed.substring(0, colon).trim();
                String value = trimmed.substring(colon + 1).trim();

                if (indent == 0) {
                    if (value.isEmpty()) {
                        currentSection = key;
                    } else {
                        currentSection = "";
                        applyKeyValue(config, key, unquote(value));
                    }
                } else {
                    String fullKey = currentSection.isEmpty() ? key : (currentSection + "." + key);
                    if (value.isEmpty()) {
                        currentListKey = fullKey;
                        currentList = new ArrayList<String>();
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        List<String> inlineList = parseInlineList(value);
                        applyList(config, fullKey, inlineList);
                    } else {
                        applyKeyValue(config, fullKey, unquote(value));
                    }
                }
            }
        }

        if (currentListKey != null && currentList != null) {
            applyList(config, currentListKey, currentList);
        }
    }

    private static void applyKeyValue(ValidatorConfig config, String fullKey, String val) {
        if ("spring.mappingMode".equals(fullKey)) {
            config.setMappingMode(UrlConflictRules.MappingMode.valueOf(val.toUpperCase()));
        } else if ("spring.useTrailingSlashMatch".equals(fullKey)) {
            config.setUseTrailingSlashMatch(Boolean.parseBoolean(val));
        } else if ("spring.useDefaultSuffixPattern".equals(fullKey)) {
            config.setUseDefaultSuffixPattern(Boolean.parseBoolean(val));
        } else if ("spring.beanNameGenerator".equals(fullKey)) {
            config.setUseFqcnBeanName("FQCN".equalsIgnoreCase(val) || val.contains("FullyQualified"));
        } else if ("scan.scanLibJars".equals(fullKey)) {
            config.setScanLibJars(Boolean.parseBoolean(val));
        } else if ("baseline".equals(fullKey)) {
            config.setBaselinePath(val);
        } else if (fullKey.startsWith("rules.")) {
            String sub = fullKey.substring("rules.".length());
            if ("ignoreMethods".equals(sub)) {
                applyList(config, fullKey, splitCsv(val));
            } else if (sub.toUpperCase().matches("[BUM]\\d{3}")) {
                config.setRuleSeverity(sub.toUpperCase(), Severity.parse(val));
            }
        } else if ("spring.controllerAnnotations".equals(fullKey)
                || "spring.mappingAnnotations".equals(fullKey)
                || "scan.includeLibJars".equals(fullKey)
                || "scan.excludeLibJars".equals(fullKey)
                || "scan.basePackages".equals(fullKey)) {
            applyList(config, fullKey, splitCsv(val));
        } else if (fullKey.startsWith("properties.")) {
            config.putProperty(fullKey.substring("properties.".length()), val);
        }
    }

    private static List<String> splitCsv(String raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        for (String part : raw.split(",")) {
            String t = unquote(part.trim());
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static void applyList(ValidatorConfig config, String fullKey, List<String> items) {
        if ("spring.controllerAnnotations".equals(fullKey)) {
            config.setControllerAnnotations(items);
        } else if ("spring.mappingAnnotations".equals(fullKey)) {
            config.setMappingAnnotations(items);
        } else if ("scan.includeLibJars".equals(fullKey)) {
            for (String s : items) config.addIncludeLibJar(s);
        } else if ("scan.excludeLibJars".equals(fullKey)) {
            for (String s : items) config.addExcludeLibJar(s);
        } else if ("scan.basePackages".equals(fullKey)) {
            for (String s : items) config.addOverrideBasePackage(s);
        } else if ("rules.ignoreMethods".equals(fullKey)) {
            for (String s : items) config.addIgnoreMethod(s);
        }
    }

    private static List<String> parseInlineList(String raw) {
        List<String> out = new ArrayList<String>();
        String inner = raw.substring(1, raw.length() - 1).trim();
        if (inner.isEmpty()) {
            return out;
        }
        for (String part : inner.split(",")) {
            String u = unquote(part.trim());
            if (!u.isEmpty()) {
                out.add(u);
            }
        }
        return out;
    }

    private static String stripComment(String line) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble) {
                return line.substring(0, i);
            }
        }
        return line;
    }

    private static int countLeadingSpaces(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    private static String unquote(String s) {
        if (s.length() >= 2 && ((s.startsWith("\"") && s.endsWith("\"")) || (s.startsWith("'") && s.endsWith("'")))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }
}
