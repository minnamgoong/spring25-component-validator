package com.validator.spring25.mapping;

import com.validator.spring25.model.SourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Represents extracted Spring 2.5 @RequestMapping endpoints and diagnostics for a @Controller bean.
 */
public final class EndpointModel {

    public static final class ParamCondition {
        private final String name;
        private final String value;     // null for presence/absence checks
        private final boolean negated;  // true for "!param" or "param!=val"
        private final String raw;

        public ParamCondition(String name, String value, boolean negated, String raw) {
            this.name = name;
            this.value = value;
            this.negated = negated;
            this.raw = raw;
        }

        public static ParamCondition parse(String rawExpr) {
            String s = rawExpr == null ? "" : rawExpr.trim();
            int neq = s.indexOf("!=");
            if (neq > 0) {
                return new ParamCondition(s.substring(0, neq).trim(), s.substring(neq + 2).trim(), true, s);
            }
            int eq = s.indexOf('=');
            if (eq > 0) {
                return new ParamCondition(s.substring(0, eq).trim(), s.substring(eq + 1).trim(), false, s);
            }
            if (s.startsWith("!")) {
                return new ParamCondition(s.substring(1).trim(), null, true, s);
            }
            return new ParamCondition(s, null, false, s);
        }

        public String getName() {
            return name;
        }

        public String getValue() {
            return value;
        }

        public boolean isNegated() {
            return negated;
        }

        public String getRaw() {
            return raw;
        }

        /**
         * Returns true if two conditions on the same parameter name cannot simultaneously hold.
         */
        public boolean contradicts(ParamCondition other) {
            if (!this.name.equals(other.name)) {
                return false;
            }
            // param=A vs param=B (A != B)
            if (!this.negated && !other.negated && this.value != null && other.value != null) {
                return !this.value.equals(other.value);
            }
            // param=A vs param!=A
            if (this.negated != other.negated && this.value != null && other.value != null) {
                return this.value.equals(other.value);
            }
            // param (or param=A) vs !param
            if (!this.negated && other.negated && other.value == null) {
                return true;
            }
            if (this.negated && !other.negated && this.value == null) {
                return true;
            }
            return false;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ParamCondition)) return false;
            ParamCondition that = (ParamCondition) o;
            return negated == that.negated && Objects.equals(name, that.name) && Objects.equals(value, that.value);
        }

        @Override
        public int hashCode() {
            return Objects.hash(name, value, negated);
        }

        @Override
        public String toString() {
            return raw;
        }
    }

    public static final class EndpointMapping {
        private final String servletName;
        private final String beanName;
        private final String ownerClassName;
        private final String declaringClassName;
        private final String methodName;
        private final String methodDescriptor;
        private final String rawPath;
        private final String normalizedPath;
        private final List<String> fullPathsWithServletPrefix;
        private final Set<String> httpMethods; // empty = ALL HTTP methods
        private final Set<ParamCondition> params;
        private final SourceLocation location;

        public EndpointMapping(String servletName, String beanName, String ownerClassName,
                               String declaringClassName, String methodName, String methodDescriptor,
                               String rawPath, String normalizedPath, List<String> fullPathsWithServletPrefix,
                               Set<String> httpMethods, Set<ParamCondition> params, SourceLocation location) {
            this.servletName = servletName;
            this.beanName = beanName;
            this.ownerClassName = ownerClassName;
            this.declaringClassName = declaringClassName;
            this.methodName = methodName;
            this.methodDescriptor = methodDescriptor;
            this.rawPath = rawPath;
            this.normalizedPath = normalizedPath;
            this.fullPathsWithServletPrefix = Collections.unmodifiableList(new ArrayList<String>(fullPathsWithServletPrefix));
            this.httpMethods = Collections.unmodifiableSet(new LinkedHashSet<String>(httpMethods));
            this.params = Collections.unmodifiableSet(new LinkedHashSet<ParamCondition>(params));
            this.location = location;
        }

        public String getServletName() {
            return servletName;
        }

        public String getBeanName() {
            return beanName;
        }

        public String getOwnerClassName() {
            return ownerClassName;
        }

        public String getDeclaringClassName() {
            return declaringClassName;
        }

        public String getMethodName() {
            return methodName;
        }

        public String getMethodDescriptor() {
            return methodDescriptor;
        }

        public String getRawPath() {
            return rawPath;
        }

        public String getNormalizedPath() {
            return normalizedPath;
        }

        public List<String> getFullPathsWithServletPrefix() {
            return fullPathsWithServletPrefix;
        }

        public Set<String> getHttpMethods() {
            return httpMethods;
        }

        public Set<ParamCondition> getParams() {
            return params;
        }

        public SourceLocation getLocation() {
            return location;
        }

        public String formatHttpMethods() {
            return httpMethods.isEmpty() ? "ALL" : String.join(",", httpMethods);
        }

        public boolean httpMethodsOverlap(EndpointMapping other) {
            if (this.httpMethods.isEmpty() || other.httpMethods.isEmpty()) {
                return true;
            }
            for (String m : this.httpMethods) {
                if (other.httpMethods.contains(m)) {
                    return true;
                }
            }
            return false;
        }

        public boolean paramsAreMutuallyExclusive(EndpointMapping other) {
            for (ParamCondition c1 : this.params) {
                for (ParamCondition c2 : other.params) {
                    if (c1.contradicts(c2)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    public static final class EmptyPathOccurrence {
        private final String detail;
        private final SourceLocation location;

        public EmptyPathOccurrence(String detail, SourceLocation location) {
            this.detail = detail;
            this.location = location;
        }

        public String getDetail() {
            return detail;
        }

        public SourceLocation getLocation() {
            return location;
        }
    }

    public static final class MalformedPathOccurrence {
        private final String rawPath;
        private final String reason;
        private final SourceLocation location;

        public MalformedPathOccurrence(String rawPath, String reason, SourceLocation location) {
            this.rawPath = rawPath;
            this.reason = reason;
            this.location = location;
        }

        public String getRawPath() {
            return rawPath;
        }

        public String getReason() {
            return reason;
        }

        public SourceLocation getLocation() {
            return location;
        }
    }

    public static final class UnmappedPublicMethod {
        private final String methodName;
        private final String descriptor;
        private final SourceLocation location;

        public UnmappedPublicMethod(String methodName, String descriptor, SourceLocation location) {
            this.methodName = methodName;
            this.descriptor = descriptor;
            this.location = location;
        }

        public String getMethodName() {
            return methodName;
        }

        public String getDescriptor() {
            return descriptor;
        }

        public SourceLocation getLocation() {
            return location;
        }
    }

    public static final class ControllerMappingSummary {
        private final String servletName;
        private final String beanName;
        private final String className;
        private final SourceLocation classLocation;
        private final List<String> classLevelPaths;
        private final int handlerMethodCount;
        private final List<EndpointMapping> endpoints;
        private final List<EmptyPathOccurrence> emptyPathOccurrences;
        private final List<MalformedPathOccurrence> malformedPaths;
        private final List<UnmappedPublicMethod> unmappedPublicMethods;

        public ControllerMappingSummary(String servletName, String beanName, String className,
                                        SourceLocation classLocation, List<String> classLevelPaths,
                                        int handlerMethodCount, List<EndpointMapping> endpoints,
                                        List<EmptyPathOccurrence> emptyPathOccurrences,
                                        List<MalformedPathOccurrence> malformedPaths,
                                        List<UnmappedPublicMethod> unmappedPublicMethods) {
            this.servletName = servletName;
            this.beanName = beanName;
            this.className = className;
            this.classLocation = classLocation;
            this.classLevelPaths = Collections.unmodifiableList(classLevelPaths);
            this.handlerMethodCount = handlerMethodCount;
            this.endpoints = Collections.unmodifiableList(endpoints);
            this.emptyPathOccurrences = Collections.unmodifiableList(emptyPathOccurrences);
            this.malformedPaths = Collections.unmodifiableList(malformedPaths);
            this.unmappedPublicMethods = Collections.unmodifiableList(unmappedPublicMethods);
        }

        public String getServletName() {
            return servletName;
        }

        public String getBeanName() {
            return beanName;
        }

        public String getClassName() {
            return className;
        }

        public SourceLocation getClassLocation() {
            return classLocation;
        }

        public List<String> getClassLevelPaths() {
            return classLevelPaths;
        }

        public int getHandlerMethodCount() {
            return handlerMethodCount;
        }

        public List<EndpointMapping> getEndpoints() {
            return endpoints;
        }

        public List<EmptyPathOccurrence> getEmptyPathOccurrences() {
            return emptyPathOccurrences;
        }

        public List<MalformedPathOccurrence> getMalformedPaths() {
            return malformedPaths;
        }

        public List<UnmappedPublicMethod> getUnmappedPublicMethods() {
            return unmappedPublicMethods;
        }
    }
}
