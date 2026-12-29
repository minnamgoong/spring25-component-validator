package com.validator.spring25.context;

import com.validator.spring25.model.SourceLocation;
import com.validator.spring25.vfs.InputArchive;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recursively parses Spring 2.5.x XML configuration files:
 * - <import resource="..."/> (relative, /WEB-INF/..., classpath:..., classpath*:...)
 * - <context:component-scan> with include-filter / exclude-filter / use-default-filters / name-generator
 * - <context:property-placeholder> and PropertyPlaceholderConfigurer for ${...} resolution
 * - DefaultAnnotationHandlerMapping settings (useDefaultSuffixPattern, alwaysUseFullPath)
 * - Optional explicit <bean id/name/class> definitions if present alongside component-scan
 */
public final class SpringXmlParser {

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\$\\{([^}:]+)(?::([^}]*))?\\}");

    public static final class FilterConfig {
        private final String type;       // annotation, assignable, regex, aspectj, custom
        private final String expression;
        private final SourceLocation location;

        public FilterConfig(String type, String expression, SourceLocation location) {
            this.type = type;
            this.expression = expression;
            this.location = location;
        }

        public String getType() {
            return type;
        }

        public String getExpression() {
            return expression;
        }

        public SourceLocation getLocation() {
            return location;
        }
    }

    public static final class ComponentScanConfig {
        private final List<String> basePackages;
        private final boolean useDefaultFilters;
        private final String nameGeneratorClass;
        private final List<FilterConfig> includeFilters;
        private final List<FilterConfig> excludeFilters;
        private final SourceLocation location;

        public ComponentScanConfig(List<String> basePackages, boolean useDefaultFilters,
                                   String nameGeneratorClass, List<FilterConfig> includeFilters,
                                   List<FilterConfig> excludeFilters, SourceLocation location) {
            this.basePackages = Collections.unmodifiableList(basePackages);
            this.useDefaultFilters = useDefaultFilters;
            this.nameGeneratorClass = nameGeneratorClass;
            this.includeFilters = Collections.unmodifiableList(includeFilters);
            this.excludeFilters = Collections.unmodifiableList(excludeFilters);
            this.location = location;
        }

        public List<String> getBasePackages() {
            return basePackages;
        }

        public boolean isUseDefaultFilters() {
            return useDefaultFilters;
        }

        public String getNameGeneratorClass() {
            return nameGeneratorClass;
        }

        public List<FilterConfig> getIncludeFilters() {
            return includeFilters;
        }

        public List<FilterConfig> getExcludeFilters() {
            return excludeFilters;
        }

        public SourceLocation getLocation() {
            return location;
        }
    }

    public static final class ExplicitBeanConfig {
        private final String id;
        private final List<String> aliases;
        private final String className;
        private final boolean abstractBean;
        private final SourceLocation location;

        public ExplicitBeanConfig(String id, List<String> aliases, String className,
                                  boolean abstractBean, SourceLocation location) {
            this.id = id;
            this.aliases = Collections.unmodifiableList(aliases);
            this.className = className;
            this.abstractBean = abstractBean;
            this.location = location;
        }

        public String getId() {
            return id;
        }

        public List<String> getAliases() {
            return aliases;
        }

        public String getClassName() {
            return className;
        }

        public boolean isAbstractBean() {
            return abstractBean;
        }

        public SourceLocation getLocation() {
            return location;
        }
    }

    public static final class ParsedXmlContext {
        private final List<String> loadedXmlFiles;
        private final List<String> missingLocations;
        private final List<ComponentScanConfig> componentScans;
        private final List<ExplicitBeanConfig> explicitBeans;
        private final Boolean useDefaultSuffixPattern; // null if not explicitly configured
        private final Boolean alwaysUseFullPath;       // null if not explicitly configured

        public ParsedXmlContext(List<String> loadedXmlFiles, List<String> missingLocations,
                                List<ComponentScanConfig> componentScans,
                                List<ExplicitBeanConfig> explicitBeans,
                                Boolean useDefaultSuffixPattern, Boolean alwaysUseFullPath) {
            this.loadedXmlFiles = Collections.unmodifiableList(loadedXmlFiles);
            this.missingLocations = Collections.unmodifiableList(missingLocations);
            this.componentScans = Collections.unmodifiableList(componentScans);
            this.explicitBeans = Collections.unmodifiableList(explicitBeans);
            this.useDefaultSuffixPattern = useDefaultSuffixPattern;
            this.alwaysUseFullPath = alwaysUseFullPath;
        }

        public List<String> getLoadedXmlFiles() {
            return loadedXmlFiles;
        }

        public List<String> getMissingLocations() {
            return missingLocations;
        }

        public List<ComponentScanConfig> getComponentScans() {
            return componentScans;
        }

        public List<ExplicitBeanConfig> getExplicitBeans() {
            return explicitBeans;
        }

        public Boolean getUseDefaultSuffixPattern() {
            return useDefaultSuffixPattern;
        }

        public Boolean getAlwaysUseFullPath() {
            return alwaysUseFullPath;
        }
    }

    private final InputArchive archive;
    private final Map<String, String> baseProperties;
    private final Predicate<String> jarNameFilter;

    public SpringXmlParser(InputArchive archive, Map<String, String> baseProperties,
                           Predicate<String> jarNameFilter) {
        this.archive = archive;
        this.baseProperties = baseProperties == null
                ? Collections.<String, String>emptyMap()
                : new LinkedHashMap<String, String>(baseProperties);
        this.jarNameFilter = jarNameFilter;
    }

    public ParsedXmlContext parseContextLocations(List<String> locations) throws IOException {
        List<String> loadedFiles = new ArrayList<String>();
        List<String> missingLocations = new ArrayList<String>();
        List<ComponentScanConfig> rawScans = new ArrayList<ComponentScanConfig>();
        List<ExplicitBeanConfig> rawBeans = new ArrayList<ExplicitBeanConfig>();
        Map<String, String> discoveredProps = new LinkedHashMap<String, String>();
        Boolean[] handlerFlags = new Boolean[2]; // [0]=useDefaultSuffixPattern, [1]=alwaysUseFullPath
        Set<String> visited = new HashSet<String>();

        for (String loc : locations) {
            String resolvedLoc = resolvePlaceholders(loc, baseProperties);
            List<InputArchive.ResourceEntry> entries = resolveResources(resolvedLoc, null);
            if (entries.isEmpty()) {
                missingLocations.add(resolvedLoc);
                continue;
            }
            for (InputArchive.ResourceEntry entry : entries) {
                parseResource(entry, visited, loadedFiles, missingLocations,
                        rawScans, rawBeans, discoveredProps, handlerFlags);
            }
        }

        // Merge properties (CLI/config overrides XML-discovered properties)
        Map<String, String> mergedProps = new LinkedHashMap<String, String>(discoveredProps);
        mergedProps.putAll(baseProperties);

        // Final placeholder pass on component-scan base-packages and filter expressions
        List<ComponentScanConfig> resolvedScans = new ArrayList<ComponentScanConfig>(rawScans.size());
        for (ComponentScanConfig scan : rawScans) {
            List<String> pkgs = new ArrayList<String>();
            for (String p : scan.getBasePackages()) {
                String r = resolvePlaceholders(p, mergedProps);
                for (String part : r.split("[,;\\s]+")) {
                    String t = part.trim();
                    if (!t.isEmpty()) {
                        pkgs.add(t);
                    }
                }
            }
            List<FilterConfig> inc = resolveFilters(scan.getIncludeFilters(), mergedProps);
            List<FilterConfig> exc = resolveFilters(scan.getExcludeFilters(), mergedProps);
            String nameGen = scan.getNameGeneratorClass() != null
                    ? resolvePlaceholders(scan.getNameGeneratorClass(), mergedProps)
                    : null;
            resolvedScans.add(new ComponentScanConfig(pkgs, scan.isUseDefaultFilters(), nameGen,
                    inc, exc, scan.getLocation()));
        }

        return new ParsedXmlContext(loadedFiles, missingLocations, resolvedScans, rawBeans,
                handlerFlags[0], handlerFlags[1]);
    }

    private List<FilterConfig> resolveFilters(List<FilterConfig> filters, Map<String, String> props) {
        List<FilterConfig> out = new ArrayList<FilterConfig>(filters.size());
        for (FilterConfig f : filters) {
            out.add(new FilterConfig(f.getType(), resolvePlaceholders(f.getExpression(), props), f.getLocation()));
        }
        return out;
    }

    private void parseResource(InputArchive.ResourceEntry entry, Set<String> visited,
                               List<String> loadedFiles, List<String> missingLocations,
                               List<ComponentScanConfig> scans, List<ExplicitBeanConfig> beans,
                               Map<String, String> discoveredProps, Boolean[] handlerFlags) throws IOException {
        String visitKey = entry.getArchiveSource() + "::" + entry.getLogicalPath();
        if (!visited.add(visitKey)) {
            return;
        }
        loadedFiles.add(entry.getLogicalPath());

        Document doc;
        try {
            doc = XmlLineNumberParser.parse(entry.getContent());
        } catch (Exception e) {
            throw new IOException("Failed to parse Spring XML [" + entry.getLogicalPath() + "]: " + e.getMessage(), e);
        }

        Element root = doc.getDocumentElement();
        if (root == null) {
            return;
        }

        // First pass: collect properties so subsequent <import resource="${...}"/> can resolve
        collectPropertiesFromElement(root, entry.getLogicalPath(), discoveredProps);

        Map<String, String> currentProps = new LinkedHashMap<String, String>(discoveredProps);
        currentProps.putAll(baseProperties);

        // Second pass: traverse child elements
        processElements(root, entry.getLogicalPath(), visited, loadedFiles, missingLocations,
                scans, beans, discoveredProps, currentProps, handlerFlags);
    }

    private void processElements(Element parent, String currentXmlPath, Set<String> visited,
                                 List<String> loadedFiles, List<String> missingLocations,
                                 List<ComponentScanConfig> scans, List<ExplicitBeanConfig> beans,
                                 Map<String, String> discoveredProps, Map<String, String> currentProps,
                                 Boolean[] handlerFlags) throws IOException {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (!(n instanceof Element)) {
                continue;
            }
            Element el = (Element) n;
            String tag = XmlLineNumberParser.localName(el);
            int line = XmlLineNumberParser.getLineNumber(el);

            if ("import".equals(tag)) {
                String res = el.getAttribute("resource");
                if (res != null && !res.trim().isEmpty()) {
                    String resolvedRes = resolvePlaceholders(res.trim(), currentProps);
                    List<InputArchive.ResourceEntry> imported = resolveResources(resolvedRes, currentXmlPath);
                    if (imported.isEmpty()) {
                        missingLocations.add(resolvedRes + " (imported from " + currentXmlPath + ":" + line + ")");
                    } else {
                        for (InputArchive.ResourceEntry imp : imported) {
                            parseResource(imp, visited, loadedFiles, missingLocations,
                                    scans, beans, discoveredProps, handlerFlags);
                        }
                    }
                }
            } else if ("component-scan".equals(tag)) {
                String basePackageAttr = el.getAttribute("base-package");
                List<String> rawPkgs = new ArrayList<String>();
                if (basePackageAttr != null && !basePackageAttr.trim().isEmpty()) {
                    for (String p : basePackageAttr.trim().split("[,;\\s]+")) {
                        if (!p.trim().isEmpty()) {
                            rawPkgs.add(p.trim());
                        }
                    }
                }
                String useDefAttr = el.getAttribute("use-default-filters");
                boolean useDefaultFilters = (useDefAttr == null || useDefAttr.trim().isEmpty())
                        || Boolean.parseBoolean(useDefAttr.trim());
                String nameGen = el.getAttribute("name-generator");
                if (nameGen != null && nameGen.trim().isEmpty()) {
                    nameGen = null;
                }

                List<FilterConfig> includes = new ArrayList<FilterConfig>();
                List<FilterConfig> excludes = new ArrayList<FilterConfig>();
                NodeList filterNodes = el.getChildNodes();
                for (int j = 0; j < filterNodes.getLength(); j++) {
                    Node fn = filterNodes.item(j);
                    if (!(fn instanceof Element)) {
                        continue;
                    }
                    Element fel = (Element) fn;
                    String fTag = XmlLineNumberParser.localName(fel);
                    if ("include-filter".equals(fTag) || "exclude-filter".equals(fTag)) {
                        String type = fel.getAttribute("type").trim();
                        String expr = fel.getAttribute("expression").trim();
                        FilterConfig fc = new FilterConfig(type, expr,
                                SourceLocation.forXml(currentXmlPath, XmlLineNumberParser.getLineNumber(fel),
                                        "<" + fTag + " type=\"" + type + "\" expression=\"" + expr + "\">"));
                        if ("include-filter".equals(fTag)) {
                            includes.add(fc);
                        } else {
                            excludes.add(fc);
                        }
                    }
                }

                scans.add(new ComponentScanConfig(rawPkgs, useDefaultFilters, nameGen, includes, excludes,
                        SourceLocation.forXml(currentXmlPath, line,
                                "<context:component-scan base-package=\"" + basePackageAttr + "\">")));
            } else if ("bean".equals(tag)) {
                String cls = el.getAttribute("class").trim();
                String id = el.getAttribute("id").trim();
                String nameAttr = el.getAttribute("name").trim();
                boolean isAbstract = "true".equalsIgnoreCase(el.getAttribute("abstract").trim());

                if (cls.endsWith("DefaultAnnotationHandlerMapping")) {
                    inspectHandlerMappingProperties(el, handlerFlags);
                }

                if (!cls.isEmpty()) {
                    List<String> aliases = new ArrayList<String>();
                    if (!nameAttr.isEmpty()) {
                        for (String part : nameAttr.split("[,;\\s]+")) {
                            if (!part.trim().isEmpty()) {
                                aliases.add(part.trim());
                            }
                        }
                    }
                    if (id.isEmpty() && !aliases.isEmpty()) {
                        id = aliases.remove(0);
                    }
                    beans.add(new ExplicitBeanConfig(id.isEmpty() ? null : id, aliases, cls, isAbstract,
                            SourceLocation.forXml(currentXmlPath, line,
                                    "<bean" + (id.isEmpty() ? "" : " id=\"" + id + "\"") + " class=\"" + cls + "\">")));
                }
            } else if ("beans".equals(tag)) {
                // Nested <beans> block (e.g., Spring profiles or nested declarations)
                processElements(el, currentXmlPath, visited, loadedFiles, missingLocations,
                        scans, beans, discoveredProps, currentProps, handlerFlags);
            }
        }
    }

    private void inspectHandlerMappingProperties(Element beanEl, Boolean[] handlerFlags) {
        NodeList nl = beanEl.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (!(n instanceof Element)) {
                continue;
            }
            Element prop = (Element) n;
            if (!"property".equals(XmlLineNumberParser.localName(prop))) {
                continue;
            }
            String propName = prop.getAttribute("name").trim();
            String propVal = prop.getAttribute("value").trim();
            if (propVal.isEmpty()) {
                NodeList vals = prop.getElementsByTagNameNS("*", "value");
                if (vals.getLength() > 0) {
                    propVal = vals.item(0).getTextContent().trim();
                }
            }
            if ("useDefaultSuffixPattern".equals(propName) && !propVal.isEmpty()) {
                handlerFlags[0] = Boolean.valueOf(Boolean.parseBoolean(propVal));
            } else if ("alwaysUseFullPath".equals(propName) && !propVal.isEmpty()) {
                handlerFlags[1] = Boolean.valueOf(Boolean.parseBoolean(propVal));
            }
        }
    }

    private void collectPropertiesFromElement(Element root, String currentXmlPath,
                                              Map<String, String> target) throws IOException {
        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node n = children.item(i);
            if (!(n instanceof Element)) {
                continue;
            }
            Element el = (Element) n;
            String tag = XmlLineNumberParser.localName(el);
            if ("property-placeholder".equals(tag)) {
                String locAttr = el.getAttribute("location");
                if (locAttr != null && !locAttr.trim().isEmpty()) {
                    for (String loc : WebXmlParser.splitConfigLocations(locAttr)) {
                        loadPropertiesResource(loc, currentXmlPath, target);
                    }
                }
            } else if ("bean".equals(tag)) {
                String cls = el.getAttribute("class").trim();
                if (cls.endsWith("PropertyPlaceholderConfigurer")) {
                    NodeList props = el.getChildNodes();
                    for (int j = 0; j < props.getLength(); j++) {
                        Node pn = props.item(j);
                        if (!(pn instanceof Element)) {
                            continue;
                        }
                        Element pel = (Element) pn;
                        if (!"property".equals(XmlLineNumberParser.localName(pel))) {
                            continue;
                        }
                        String pName = pel.getAttribute("name").trim();
                        if ("location".equals(pName) || "locations".equals(pName)) {
                            String v = pel.getAttribute("value").trim();
                            if (!v.isEmpty()) {
                                for (String loc : WebXmlParser.splitConfigLocations(v)) {
                                    loadPropertiesResource(loc, currentXmlPath, target);
                                }
                            }
                            NodeList valNodes = pel.getElementsByTagNameNS("*", "value");
                            for (int k = 0; k < valNodes.getLength(); k++) {
                                String item = valNodes.item(k).getTextContent().trim();
                                if (!item.isEmpty()) {
                                    loadPropertiesResource(item, currentXmlPath, target);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private void loadPropertiesResource(String location, String currentXmlPath,
                                        Map<String, String> target) throws IOException {
        List<InputArchive.ResourceEntry> entries = resolveResources(location, currentXmlPath);
        for (InputArchive.ResourceEntry entry : entries) {
            Properties props = new Properties();
            try {
                props.load(new ByteArrayInputStream(entry.getContent()));
                for (String key : props.stringPropertyNames()) {
                    target.put(key, props.getProperty(key));
                }
            } catch (Exception ignored) {
                // Ignore unparseable/binary property resources
            }
        }
    }

    private List<InputArchive.ResourceEntry> resolveResources(String location, String parentXmlPath) throws IOException {
        if (location == null || location.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String loc = location.trim();
        if (loc.startsWith("classpath*:")) {
            return archive.findClasspathResources(loc.substring("classpath*:".length()), true, jarNameFilter);
        }
        if (loc.startsWith("classpath:")) {
            return archive.findClasspathResources(loc.substring("classpath:".length()), false, jarNameFilter);
        }

        // Relative path inside another XML
        if (parentXmlPath != null && !loc.startsWith("/")) {
            if (parentXmlPath.startsWith("classpath:")) {
                String parentRel = parentXmlPath.substring("classpath:".length());
                String resolved = resolveRelativePath(parentRel, loc);
                return archive.findClasspathResources(resolved, false, jarNameFilter);
            } else {
                String resolved = resolveRelativePath(parentXmlPath, loc);
                return archive.findWebInfResources(resolved);
            }
        }

        return archive.findWebInfResources(loc);
    }

    static String resolveRelativePath(String baseFilePath, String relative) {
        String normBase = baseFilePath.replace('\\', '/');
        int lastSlash = normBase.lastIndexOf('/');
        String dir = lastSlash >= 0 ? normBase.substring(0, lastSlash + 1) : "";
        String combined = dir + relative.replace('\\', '/');
        // Collapse ./ and ../
        String[] parts = combined.split("/");
        List<String> stack = new ArrayList<String>();
        for (String p : parts) {
            if (p.isEmpty() || ".".equals(p)) {
                continue;
            }
            if ("..".equals(p)) {
                if (!stack.isEmpty()) {
                    stack.remove(stack.size() - 1);
                }
            } else {
                stack.add(p);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stack.size(); i++) {
            if (i > 0) sb.append('/');
            sb.append(stack.get(i));
        }
        return sb.toString();
    }

    public static String resolvePlaceholders(String input, Map<String, String> properties) {
        if (input == null || input.indexOf("${") == -1) {
            return input;
        }
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(input);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String key = matcher.group(1);
            String defaultVal = matcher.group(2);
            String replacement = properties != null ? properties.get(key) : null;
            if (replacement == null) {
                replacement = defaultVal != null ? defaultVal : matcher.group(0);
            }
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
