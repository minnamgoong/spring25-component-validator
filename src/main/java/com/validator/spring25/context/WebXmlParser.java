package com.validator.spring25.context;

import com.validator.spring25.vfs.InputArchive;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses WEB-INF/web.xml to discover the Root WebApplicationContext (ContextLoaderListener)
 * and all DispatcherServlet child contexts along with their servlet-mapping URL patterns.
 */
public final class WebXmlParser {

    public static final class WebXmlTopology {
        private final boolean webXmlFound;
        private final boolean hasRootContext;
        private final List<String> rootConfigLocations;
        private final List<ServletConfig> servlets;

        public WebXmlTopology(boolean webXmlFound, boolean hasRootContext,
                              List<String> rootConfigLocations, List<ServletConfig> servlets) {
            this.webXmlFound = webXmlFound;
            this.hasRootContext = hasRootContext;
            this.rootConfigLocations = Collections.unmodifiableList(rootConfigLocations);
            this.servlets = Collections.unmodifiableList(servlets);
        }

        public boolean isWebXmlFound() {
            return webXmlFound;
        }

        public boolean hasRootContext() {
            return hasRootContext;
        }

        public List<String> getRootConfigLocations() {
            return rootConfigLocations;
        }

        public List<ServletConfig> getServlets() {
            return servlets;
        }
    }

    public static final class ServletConfig {
        private final String servletName;
        private final String servletClass;
        private final List<String> configLocations;
        private final List<String> urlPatterns;
        private final int lineNumber;

        public ServletConfig(String servletName, String servletClass, List<String> configLocations,
                             List<String> urlPatterns, int lineNumber) {
            this.servletName = servletName;
            this.servletClass = servletClass;
            this.configLocations = Collections.unmodifiableList(configLocations);
            this.urlPatterns = Collections.unmodifiableList(urlPatterns);
            this.lineNumber = lineNumber;
        }

        public String getServletName() {
            return servletName;
        }

        public String getServletClass() {
            return servletClass;
        }

        public List<String> getConfigLocations() {
            return configLocations;
        }

        public List<String> getUrlPatterns() {
            return urlPatterns;
        }

        public int getLineNumber() {
            return lineNumber;
        }
    }

    public WebXmlTopology parse(InputArchive archive) throws IOException {
        byte[] webXmlBytes = archive.readWebInfResource("WEB-INF/web.xml");
        if (webXmlBytes == null) {
            return new WebXmlTopology(false, false, Collections.<String>emptyList(),
                    Collections.<ServletConfig>emptyList());
        }

        Document doc;
        try {
            doc = XmlLineNumberParser.parse(webXmlBytes);
        } catch (Exception e) {
            throw new IOException("Failed to parse WEB-INF/web.xml: " + e.getMessage(), e);
        }

        Element root = doc.getDocumentElement();
        boolean hasContextLoaderListener = false;
        List<String> rootLocations = new ArrayList<String>();
        Map<String, List<String>> servletMappings = new LinkedHashMap<String, List<String>>();
        List<Element> servletElements = new ArrayList<Element>();

        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (!(node instanceof Element)) {
                continue;
            }
            Element el = (Element) node;
            String tag = XmlLineNumberParser.localName(el);
            if ("context-param".equals(tag)) {
                String paramName = childText(el, "param-name");
                if ("contextConfigLocation".equals(paramName)) {
                    String paramVal = childText(el, "param-value");
                    rootLocations.addAll(splitConfigLocations(paramVal));
                }
            } else if ("listener".equals(tag)) {
                String listenerClass = childText(el, "listener-class");
                if (listenerClass != null && listenerClass.contains("ContextLoaderListener")) {
                    hasContextLoaderListener = true;
                }
            } else if ("servlet".equals(tag)) {
                servletElements.add(el);
            } else if ("servlet-mapping".equals(tag)) {
                String sName = childText(el, "servlet-name");
                if (sName != null) {
                    List<String> patterns = servletMappings.get(sName);
                    if (patterns == null) {
                        patterns = new ArrayList<String>();
                        servletMappings.put(sName, patterns);
                    }
                    NodeList sub = el.getChildNodes();
                    for (int j = 0; j < sub.getLength(); j++) {
                        Node sn = sub.item(j);
                        if (sn instanceof Element && "url-pattern".equals(XmlLineNumberParser.localName((Element) sn))) {
                            String pat = sn.getTextContent().trim();
                            if (!pat.isEmpty()) {
                                patterns.add(pat);
                            }
                        }
                    }
                }
            }
        }

        boolean hasRoot = hasContextLoaderListener || !rootLocations.isEmpty();
        if (hasRoot && rootLocations.isEmpty()) {
            rootLocations.add("/WEB-INF/applicationContext.xml");
        }

        List<ServletConfig> servlets = new ArrayList<ServletConfig>();
        for (Element servletEl : servletElements) {
            String servletName = childText(servletEl, "servlet-name");
            String servletClass = childText(servletEl, "servlet-class");
            if (servletName == null || servletClass == null) {
                continue;
            }
            if (!isDispatcherServlet(servletClass)) {
                continue;
            }
            List<String> locations = new ArrayList<String>();
            NodeList sub = servletEl.getChildNodes();
            for (int j = 0; j < sub.getLength(); j++) {
                Node sn = sub.item(j);
                if (sn instanceof Element && "init-param".equals(XmlLineNumberParser.localName((Element) sn))) {
                    String pName = childText((Element) sn, "param-name");
                    if ("contextConfigLocation".equals(pName)) {
                        String pVal = childText((Element) sn, "param-value");
                        locations.addAll(splitConfigLocations(pVal));
                    }
                }
            }
            if (locations.isEmpty()) {
                locations.add("/WEB-INF/" + servletName + "-servlet.xml");
            }
            List<String> patterns = servletMappings.get(servletName);
            if (patterns == null) {
                patterns = Collections.emptyList();
            }
            servlets.add(new ServletConfig(servletName, servletClass, locations, patterns,
                    XmlLineNumberParser.getLineNumber(servletEl)));
        }

        return new WebXmlTopology(true, hasRoot, rootLocations, servlets);
    }

    private boolean isDispatcherServlet(String servletClass) {
        return "org.springframework.web.servlet.DispatcherServlet".equals(servletClass)
                || servletClass.endsWith(".DispatcherServlet")
                || servletClass.endsWith("DispatcherServlet");
    }

    private String childText(Element parent, String childTagName) {
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n instanceof Element && childTagName.equals(XmlLineNumberParser.localName((Element) n))) {
                return n.getTextContent().trim();
            }
        }
        return null;
    }

    public static List<String> splitConfigLocations(String raw) {
        List<String> result = new ArrayList<String>();
        if (raw == null || raw.trim().isEmpty()) {
            return result;
        }
        String[] parts = raw.trim().split("[,;\\s]+");
        for (String p : parts) {
            String trimmed = p.trim();
            if (!trimmed.isEmpty()) {
                result.add(trimmed);
            }
        }
        return result;
    }
}
