package com.validator.spring25.context;

import com.validator.spring25.model.ClassMetadata;
import com.validator.spring25.model.SourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Models the Root WebApplicationContext, child DispatcherServlet contexts,
 * and every registered Bean (from component-scan and any explicit XML beans).
 */
public final class ContextGraph {

    public enum RegistrationSource {
        COMPONENT_SCAN,
        XML_BEAN
    }

    public static final class BeanRegistration {
        private final String beanName;
        private final Set<String> aliases;
        private final String className;
        private final ClassMetadata classMetadata; // may be null for external XML bean class
        private final boolean controller;
        private final RegistrationSource source;
        private final SourceLocation classLocation;
        private final SourceLocation registrationLocation;
        private final List<String> conflictingStereotypeNames;

        public BeanRegistration(String beanName, Set<String> aliases, String className,
                                ClassMetadata classMetadata, boolean controller,
                                RegistrationSource source, SourceLocation classLocation,
                                SourceLocation registrationLocation,
                                List<String> conflictingStereotypeNames) {
            this.beanName = beanName;
            this.aliases = Collections.unmodifiableSet(new LinkedHashSet<String>(aliases));
            this.className = className;
            this.classMetadata = classMetadata;
            this.controller = controller;
            this.source = source;
            this.classLocation = classLocation;
            this.registrationLocation = registrationLocation;
            this.conflictingStereotypeNames = conflictingStereotypeNames == null
                    ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(conflictingStereotypeNames));
        }

        public String getBeanName() {
            return beanName;
        }

        public Set<String> getAliases() {
            return aliases;
        }

        public String getClassName() {
            return className;
        }

        public ClassMetadata getClassMetadata() {
            return classMetadata;
        }

        public boolean isController() {
            return controller;
        }

        public RegistrationSource getSource() {
            return source;
        }

        public SourceLocation getClassLocation() {
            return classLocation;
        }

        public SourceLocation getRegistrationLocation() {
            return registrationLocation;
        }

        public List<String> getConflictingStereotypeNames() {
            return conflictingStereotypeNames;
        }
    }

    public static final class SpringContextModel {
        private final String name;
        private final boolean root;
        private final List<String> servletUrlPatterns;
        private final List<String> loadedXmlFiles;
        private final List<String> missingXmlLocations;
        private final List<SpringXmlParser.ComponentScanConfig> componentScans;
        private final List<BeanRegistration> beans;
        private final Map<String, List<BeanRegistration>> beansByName;
        private final Map<String, List<BeanRegistration>> beansByClassName;
        private final Boolean useDefaultSuffixPattern;
        private final Boolean alwaysUseFullPath;

        public SpringContextModel(String name, boolean root, List<String> servletUrlPatterns,
                                  List<String> loadedXmlFiles, List<String> missingXmlLocations,
                                  List<SpringXmlParser.ComponentScanConfig> componentScans,
                                  List<BeanRegistration> beans,
                                  Boolean useDefaultSuffixPattern, Boolean alwaysUseFullPath) {
            this.name = name;
            this.root = root;
            this.servletUrlPatterns = Collections.unmodifiableList(new ArrayList<String>(servletUrlPatterns));
            this.loadedXmlFiles = Collections.unmodifiableList(new ArrayList<String>(loadedXmlFiles));
            this.missingXmlLocations = Collections.unmodifiableList(new ArrayList<String>(missingXmlLocations));
            this.componentScans = Collections.unmodifiableList(new ArrayList<SpringXmlParser.ComponentScanConfig>(componentScans));
            this.beans = Collections.unmodifiableList(new ArrayList<BeanRegistration>(beans));
            this.useDefaultSuffixPattern = useDefaultSuffixPattern;
            this.alwaysUseFullPath = alwaysUseFullPath;

            Map<String, List<BeanRegistration>> byName = new LinkedHashMap<String, List<BeanRegistration>>();
            Map<String, List<BeanRegistration>> byClass = new LinkedHashMap<String, List<BeanRegistration>>();
            for (BeanRegistration reg : beans) {
                addToMap(byName, reg.getBeanName(), reg);
                for (String alias : reg.getAliases()) {
                    if (!alias.equals(reg.getBeanName())) {
                        addToMap(byName, alias, reg);
                    }
                }
                addToMap(byClass, reg.getClassName(), reg);
            }
            this.beansByName = Collections.unmodifiableMap(byName);
            this.beansByClassName = Collections.unmodifiableMap(byClass);
        }

        private static void addToMap(Map<String, List<BeanRegistration>> map, String key, BeanRegistration reg) {
            if (key == null || key.isEmpty()) {
                return;
            }
            List<BeanRegistration> list = map.get(key);
            if (list == null) {
                list = new ArrayList<BeanRegistration>();
                map.put(key, list);
            }
            list.add(reg);
        }

        public String getName() {
            return name;
        }

        public boolean isRoot() {
            return root;
        }

        public List<String> getServletUrlPatterns() {
            return servletUrlPatterns;
        }

        public List<String> getLoadedXmlFiles() {
            return loadedXmlFiles;
        }

        public List<String> getMissingXmlLocations() {
            return missingXmlLocations;
        }

        public List<SpringXmlParser.ComponentScanConfig> getComponentScans() {
            return componentScans;
        }

        public List<BeanRegistration> getBeans() {
            return beans;
        }

        public Map<String, List<BeanRegistration>> getBeansByName() {
            return beansByName;
        }

        public Map<String, List<BeanRegistration>> getBeansByClassName() {
            return beansByClassName;
        }

        public List<BeanRegistration> getControllerBeans() {
            List<BeanRegistration> result = new ArrayList<BeanRegistration>();
            for (BeanRegistration reg : beans) {
                if (reg.isController()) {
                    result.add(reg);
                }
            }
            return result;
        }

        public Boolean getUseDefaultSuffixPattern() {
            return useDefaultSuffixPattern;
        }

        public Boolean getAlwaysUseFullPath() {
            return alwaysUseFullPath;
        }
    }

    private final SpringContextModel rootContext; // nullable
    private final List<SpringContextModel> servletContexts;

    public ContextGraph(SpringContextModel rootContext, List<SpringContextModel> servletContexts) {
        this.rootContext = rootContext;
        this.servletContexts = Collections.unmodifiableList(new ArrayList<SpringContextModel>(servletContexts));
    }

    public SpringContextModel getRootContext() {
        return rootContext;
    }

    public List<SpringContextModel> getServletContexts() {
        return servletContexts;
    }

    public List<SpringContextModel> getAllContexts() {
        List<SpringContextModel> all = new ArrayList<SpringContextModel>();
        if (rootContext != null) {
            all.add(rootContext);
        }
        all.addAll(servletContexts);
        return all;
    }
}
