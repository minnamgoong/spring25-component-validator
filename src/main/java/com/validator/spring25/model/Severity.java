package com.validator.spring25.model;

public enum Severity {
    ERROR(3),
    WARN(2),
    INFO(1),
    OFF(0);

    private final int level;

    Severity(int level) {
        this.level = level;
    }

    public int getLevel() {
        return level;
    }

    public static Severity parse(String value) {
        if (value == null) {
            return null;
        }
        String upper = value.trim().toUpperCase();
        if ("WARNING".equals(upper)) {
            return WARN;
        }
        if ("DISABLED".equals(upper) || "NONE".equals(upper)) {
            return OFF;
        }
        return Severity.valueOf(upper);
    }
}
