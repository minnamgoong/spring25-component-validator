package com.validator.spring25.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class AnnotationData {

    public static final class EnumValue {
        private final String enumClassName;
        private final String constantName;

        public EnumValue(String enumClassName, String constantName) {
            this.enumClassName = enumClassName;
            this.constantName = constantName;
        }

        public String getEnumClassName() {
            return enumClassName;
        }

        public String getConstantName() {
            return constantName;
        }

        @Override
        public String toString() {
            return enumClassName + "." + constantName;
        }
    }

    private final String className;
    private final Map<String, Object> attributes;

    public AnnotationData(String className, Map<String, Object> attributes) {
        this.className = className;
        this.attributes = Collections.unmodifiableMap(new LinkedHashMap<String, Object>(attributes));
    }

    public String getClassName() {
        return className;
    }

    public Map<String, Object> getAttributes() {
        return attributes;
    }

    public Object getAttribute(String key) {
        return attributes.get(key);
    }

    public String getString(String key) {
        Object val = attributes.get(key);
        if (val instanceof String) {
            return (String) val;
        }
        return null;
    }

    public List<String> getStringList(String key) {
        Object val = attributes.get(key);
        if (val == null) {
            return Collections.emptyList();
        }
        if (val instanceof String) {
            return Collections.singletonList((String) val);
        }
        if (val instanceof List) {
            List<?> raw = (List<?>) val;
            List<String> out = new ArrayList<String>(raw.size());
            for (Object item : raw) {
                if (item != null) {
                    out.add(String.valueOf(item));
                }
            }
            return out;
        }
        return Collections.singletonList(String.valueOf(val));
    }

    public List<String> getEnumConstantNames(String key) {
        Object val = attributes.get(key);
        if (val == null) {
            return Collections.emptyList();
        }
        if (val instanceof EnumValue) {
            return Collections.singletonList(((EnumValue) val).getConstantName());
        }
        if (val instanceof List) {
            List<?> raw = (List<?>) val;
            List<String> out = new ArrayList<String>(raw.size());
            for (Object item : raw) {
                if (item instanceof EnumValue) {
                    out.add(((EnumValue) item).getConstantName());
                } else if (item != null) {
                    out.add(String.valueOf(item));
                }
            }
            return out;
        }
        return Collections.emptyList();
    }

    public boolean hasAttribute(String key) {
        return attributes.containsKey(key);
    }
}
