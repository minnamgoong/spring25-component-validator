package com.validator.spring25.cli;

import com.validator.spring25.config.SimpleYamlConfigLoader;
import com.validator.spring25.config.ValidatorConfig;
import com.validator.spring25.report.ConsoleReporter;
import com.validator.spring25.report.JUnitXmlReporter;
import com.validator.spring25.report.JsonReporter;
import com.validator.spring25.rules.BaselineFilter;
import com.validator.spring25.rules.UrlConflictRules;
import com.validator.spring25.rules.ValidationEngine;
import com.validator.spring25.vfs.DirectoryInputArchive;
import com.validator.spring25.vfs.InputArchive;
import com.validator.spring25.vfs.WarInputArchive;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * CLI Entrypoint for Spring 2.5 Static Validator.
 * Exit codes:
 *   0 = PASS (no ERRORs, and no WARNs if --fail-on-warn is set)
 *   1 = FAIL (validation violations detected)
 *   2 = INVALID USAGE / IO ERROR
 */
public final class Main {

    public static final String VERSION = "1.0.2";

    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        System.exit(code);
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        CliOptions opts;
        try {
            opts = CliOptions.parse(args);
        } catch (IllegalArgumentException e) {
            err.println("Error: " + e.getMessage());
            err.println("Run with --help for usage.");
            return 2;
        }

        if (opts.help) {
            printUsage(out);
            return 0;
        }
        if (opts.version) {
            out.println("spring25-validator " + VERSION);
            return 0;
        }

        if (opts.warPath == null && opts.classesDirs.isEmpty()) {
            err.println("Error: Either --war <file|dir> or --classes-dir <dir> must be specified.");
            printUsage(err);
            return 2;
        }

        try {
            ValidatorConfig config = opts.configFile != null
                    ? SimpleYamlConfigLoader.load(opts.configFile)
                    : new ValidatorConfig();

            // CLI overrides
            if (opts.mappingMode != null) {
                config.setMappingMode(opts.mappingMode);
            }
            if (opts.noLibScan) {
                config.setScanLibJars(false);
            }
            for (String pkg : opts.basePackages) {
                config.addOverrideBasePackage(pkg);
            }
            for (File propsFile : opts.propsFiles) {
                Properties p = new Properties();
                try (InputStreamReader r = new InputStreamReader(new FileInputStream(propsFile), StandardCharsets.UTF_8)) {
                    p.load(r);
                }
                for (String k : p.stringPropertyNames()) {
                    config.putProperty(k, p.getProperty(k));
                }
            }
            for (Map.Entry<String, String> prop : opts.cliProperties.entrySet()) {
                config.putProperty(prop.getKey(), prop.getValue());
            }

            File baselineFile = opts.baselineFile;
            if (baselineFile == null && config.getBaselinePath() != null && !config.getBaselinePath().isEmpty()) {
                baselineFile = new File(config.getBaselinePath());
            }
            BaselineFilter baselineFilter = (opts.generateBaselineFile == null && baselineFile != null)
                    ? BaselineFilter.load(baselineFile)
                    : BaselineFilter.empty();

            ValidationEngine.ValidationResult result;
            try (InputArchive archive = openArchive(opts)) {
                ValidationEngine engine = new ValidationEngine(config, baselineFilter);
                result = engine.validate(archive);
            }

            if (opts.generateBaselineFile != null) {
                BaselineFilter.write(opts.generateBaselineFile, result.getAllRawIssues());
                out.println("Baseline written to " + opts.generateBaselineFile.getAbsolutePath()
                        + " (" + result.getAllRawIssues().size() + " issue fingerprint(s)).");
            }

            if (opts.formats.contains("console")) {
                boolean useColor = !opts.noColor && (System.console() != null);
                new ConsoleReporter(useColor, opts.verbose).print(result, out);
            }

            if (opts.formats.contains("json") || opts.jsonOutFile != null) {
                JsonReporter jsonReporter = new JsonReporter();
                if (opts.jsonOutFile != null) {
                    jsonReporter.writeToFile(result, opts.jsonOutFile);
                } else {
                    out.println(jsonReporter.format(result));
                }
            }

            if (opts.formats.contains("junit") || opts.junitOutFile != null) {
                JUnitXmlReporter junitReporter = new JUnitXmlReporter();
                if (opts.junitOutFile != null) {
                    junitReporter.writeToFile(result, opts.junitOutFile, opts.failOnWarn);
                } else {
                    out.println(junitReporter.format(result, opts.failOnWarn));
                }
            }

            if (result.hasErrors() || (opts.failOnWarn && result.hasWarnings())) {
                return 1;
            }
            return 0;
        } catch (Exception e) {
            err.println("Validation failed with error: " + e.getMessage());
            if (opts.verbose) {
                e.printStackTrace(err);
            }
            return 2;
        }
    }

    private static InputArchive openArchive(CliOptions opts) throws IOException {
        if (opts.warPath != null) {
            File target = new File(opts.warPath);
            if (!target.exists()) {
                throw new IOException("WAR target does not exist: " + target.getAbsolutePath());
            }
            if (target.isDirectory()) {
                return DirectoryInputArchive.fromExplodedWar(target);
            }
            return new WarInputArchive(target);
        }
        return DirectoryInputArchive.fromSeparateDirs(
                opts.classesDirs, opts.resourcesDirs, opts.webInfDir, opts.libDirs);
    }

    private static void printUsage(PrintStream out) {
        out.println("Spring 2.5 Static Validator v" + VERSION);
        out.println("Detects duplicate beans, URL conflicts, and missing URLs before Spring context load.");
        out.println();
        out.println("Usage:");
        out.println("  java -jar spring25-validator.jar --war <app.war | exploded-war-dir> [options]");
        out.println("  java -jar spring25-validator.jar --classes-dir <dir> --web-inf <WEB-INF-dir> [options]");
        out.println();
        out.println("Input Options:");
        out.println("  --war <path>                 Path to packaged .war file or exploded WAR directory");
        out.println("  --classes-dir <path>         Compiled classes directory (repeatable)");
        out.println("  --resources-dir <path>       Classpath resources directory (repeatable)");
        out.println("  --web-inf <path>             Path to WEB-INF directory (contains web.xml & servlet XMLs)");
        out.println("  --lib-dir <path>             Directory containing dependency JARs or single JAR (repeatable)");
        out.println("  --base-package <pkgs>        Comma-separated base package(s) (optional standalone mode)");
        out.println("  --no-lib-scan                Skip scanning classes inside WEB-INF/lib/*.jar");
        out.println();
        out.println("Configuration & Baseline Options:");
        out.println("  --config <path>              Path to validator.yml or validator.properties");
        out.println("  --mapping-mode <mode>        SPRING_2_5_STRICT (default) | SPRING_3_1_COMPAT");
        out.println("  --props <path>               Properties file for ${...} XML placeholders (repeatable)");
        out.println("  -D<key>=<value>              Override a ${...} placeholder property");
        out.println("  --baseline <path>            Suppress legacy issues listed in baseline JSON");
        out.println("  --generate-baseline <path>   Write all current issue fingerprints to baseline JSON");
        out.println();
        out.println("Output & Behavior Options:");
        out.println("  --format <list>              Comma-separated: console (default), json, junit");
        out.println("  --json-out <path>            Write JSON report to file");
        out.println("  --junit-out <path>           Write JUnit XML report to file");
        out.println("  --fail-on-warn               Exit with code 1 on WARN issues as well as ERROR");
        out.println("  --verbose                    Print XML loading and servlet topology diagnostics");
        out.println("  --no-color                   Disable ANSI color output");
        out.println("  -h, --help                   Show this help");
        out.println("  -v, --version                Show version");
    }

    static final class CliOptions {
        boolean help;
        boolean version;
        String warPath;
        final List<File> classesDirs = new ArrayList<File>();
        final List<File> resourcesDirs = new ArrayList<File>();
        File webInfDir;
        final List<File> libDirs = new ArrayList<File>();
        final List<String> basePackages = new ArrayList<String>();
        boolean noLibScan;
        File configFile;
        UrlConflictRules.MappingMode mappingMode;
        final List<File> propsFiles = new ArrayList<File>();
        final Map<String, String> cliProperties = new LinkedHashMap<String, String>();
        File baselineFile;
        File generateBaselineFile;
        final Set<String> formats = new LinkedHashSet<String>();
        File jsonOutFile;
        File junitOutFile;
        boolean failOnWarn;
        boolean verbose;
        boolean noColor;

        static CliOptions parse(String[] args) {
            CliOptions o = new CliOptions();
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if ("-h".equals(arg) || "--help".equals(arg)) {
                    o.help = true;
                } else if ("-v".equals(arg) || "--version".equals(arg)) {
                    o.version = true;
                } else if ("--war".equals(arg)) {
                    o.warPath = requireValue(args, ++i, "--war");
                } else if ("--classes-dir".equals(arg)) {
                    o.classesDirs.add(new File(requireValue(args, ++i, "--classes-dir")));
                } else if ("--resources-dir".equals(arg)) {
                    o.resourcesDirs.add(new File(requireValue(args, ++i, "--resources-dir")));
                } else if ("--web-inf".equals(arg)) {
                    o.webInfDir = new File(requireValue(args, ++i, "--web-inf"));
                } else if ("--lib-dir".equals(arg)) {
                    o.libDirs.add(new File(requireValue(args, ++i, "--lib-dir")));
                } else if ("--base-package".equals(arg)) {
                    String val = requireValue(args, ++i, "--base-package");
                    for (String p : val.split("[,;\\s]+")) {
                        if (!p.trim().isEmpty()) o.basePackages.add(p.trim());
                    }
                } else if ("--no-lib-scan".equals(arg)) {
                    o.noLibScan = true;
                } else if ("--config".equals(arg)) {
                    o.configFile = new File(requireValue(args, ++i, "--config"));
                } else if ("--mapping-mode".equals(arg)) {
                    o.mappingMode = UrlConflictRules.MappingMode.valueOf(
                            requireValue(args, ++i, "--mapping-mode").trim().toUpperCase());
                } else if ("--props".equals(arg)) {
                    o.propsFiles.add(new File(requireValue(args, ++i, "--props")));
                } else if (arg.startsWith("-D") && arg.contains("=")) {
                    int eq = arg.indexOf('=');
                    o.cliProperties.put(arg.substring(2, eq), arg.substring(eq + 1));
                } else if ("--baseline".equals(arg)) {
                    o.baselineFile = new File(requireValue(args, ++i, "--baseline"));
                } else if ("--generate-baseline".equals(arg)) {
                    o.generateBaselineFile = new File(requireValue(args, ++i, "--generate-baseline"));
                } else if ("--format".equals(arg)) {
                    String val = requireValue(args, ++i, "--format");
                    o.formats.addAll(Arrays.asList(val.toLowerCase().split("[,\\s]+")));
                } else if ("--json-out".equals(arg)) {
                    o.jsonOutFile = new File(requireValue(args, ++i, "--json-out"));
                } else if ("--junit-out".equals(arg)) {
                    o.junitOutFile = new File(requireValue(args, ++i, "--junit-out"));
                } else if ("--fail-on-warn".equals(arg)) {
                    o.failOnWarn = true;
                } else if ("--verbose".equals(arg)) {
                    o.verbose = true;
                } else if ("--no-color".equals(arg)) {
                    o.noColor = true;
                } else {
                    throw new IllegalArgumentException("Unknown argument: " + arg);
                }
            }
            if (o.formats.isEmpty()) {
                o.formats.add("console");
            }
            return o;
        }

        private static String requireValue(String[] args, int idx, String flag) {
            if (idx >= args.length) {
                throw new IllegalArgumentException("Missing value for " + flag);
            }
            return args[idx];
        }
    }
}
