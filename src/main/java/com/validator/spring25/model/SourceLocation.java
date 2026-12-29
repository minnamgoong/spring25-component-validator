package com.validator.spring25.model;

import java.util.Objects;

public final class SourceLocation {
    private final String symbol;        // e.g. com.app.UserController#getUser or XML element
    private final String filePath;      // e.g. UserController.java or WEB-INF/dispatcher-servlet.xml
    private final int lineNumber;       // 1-based, or -1 if unknown
    private final String archiveSource; // e.g. WEB-INF/classes or WEB-INF/lib/common.jar

    public SourceLocation(String symbol, String filePath, int lineNumber, String archiveSource) {
        this.symbol = symbol;
        this.filePath = filePath;
        this.lineNumber = lineNumber;
        this.archiveSource = archiveSource;
    }

    public static SourceLocation forClass(String className, String sourceFile, String archiveSource) {
        return new SourceLocation(className, sourceFile, -1, archiveSource);
    }

    public static SourceLocation forMethod(String className, String methodName, String sourceFile,
                                           int lineNumber, String archiveSource) {
        return new SourceLocation(className + "#" + methodName, sourceFile, lineNumber, archiveSource);
    }

    public static SourceLocation forXml(String xmlPath, int lineNumber, String detail) {
        return new SourceLocation(detail, xmlPath, lineNumber, null);
    }

    public String getSymbol() {
        return symbol;
    }

    public String getFilePath() {
        return filePath;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    public String getArchiveSource() {
        return archiveSource;
    }

    public String format() {
        StringBuilder sb = new StringBuilder();
        if (symbol != null && !symbol.isEmpty()) {
            sb.append(symbol);
        }
        if (filePath != null && !filePath.isEmpty()) {
            if (sb.length() > 0) {
                sb.append(" (");
            }
            sb.append(filePath);
            if (lineNumber > 0) {
                sb.append(':').append(lineNumber);
            }
            if (symbol != null && !symbol.isEmpty()) {
                sb.append(')');
            }
        } else if (lineNumber > 0) {
            sb.append(':').append(lineNumber);
        }
        if (archiveSource != null && !archiveSource.isEmpty() && !"WEB-INF/classes".equals(archiveSource)) {
            sb.append(" [").append(archiveSource).append(']');
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return format();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SourceLocation)) return false;
        SourceLocation that = (SourceLocation) o;
        return lineNumber == that.lineNumber
                && Objects.equals(symbol, that.symbol)
                && Objects.equals(filePath, that.filePath)
                && Objects.equals(archiveSource, that.archiveSource);
    }

    @Override
    public int hashCode() {
        return Objects.hash(symbol, filePath, lineNumber, archiveSource);
    }
}
