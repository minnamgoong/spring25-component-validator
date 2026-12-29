package com.validator.spring25.mapping;

import com.validator.spring25.context.AntPathMatcher;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * URL path combination, normalization, syntax checks, and Ant pattern ambiguity detection
 * tailored to Spring 2.5.x DefaultAnnotationHandlerMapping.
 */
public final class AntPathNormalizer {

    private static final AntPathMatcher MATCHER = new AntPathMatcher();
    private static final Pattern URI_TEMPLATE_VAR = Pattern.compile("\\{[^/]+?\\}");

    private AntPathNormalizer() {
    }

    public static String combine(String classPath, String methodPath) {
        String c = classPath == null ? "" : classPath.trim();
        String m = methodPath == null ? "" : methodPath.trim();
        if (c.isEmpty() && m.isEmpty()) {
            return "";
        }
        String combined = MATCHER.combine(c, m);
        return normalize(combined);
    }

    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return "";
        }
        if (!s.startsWith("/")) {
            s = "/" + s;
        }
        // Collapse repeated slashes (e.g., // -> /)
        StringBuilder sb = new StringBuilder(s.length());
        boolean prevSlash = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '/') {
                if (!prevSlash) {
                    sb.append(ch);
                }
                prevSlash = true;
            } else {
                sb.append(ch);
                prevSlash = false;
            }
        }
        return sb.toString();
    }

    public static String stripTrailingSlash(String normalizedPath) {
        if (normalizedPath == null || normalizedPath.length() <= 1) {
            return normalizedPath;
        }
        String s = normalizedPath;
        while (s.length() > 1 && s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /**
     * Checks if path has a suffix/extension on its final segment (e.g., /users.json or /users.do).
     */
    public static boolean hasExtension(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        int lastSlash = path.lastIndexOf('/');
        int lastDot = path.lastIndexOf('.');
        return lastDot > lastSlash && lastDot < path.length() - 1;
    }

    /**
     * Returns path without its final file extension if present (/users.json -> /users).
     */
    public static String stripExtension(String path) {
        if (!hasExtension(path)) {
            return path;
        }
        int lastDot = path.lastIndexOf('.');
        return path.substring(0, lastDot);
    }

    /**
     * Replaces URI template variables ({id}, {userId:.*}) with a canonical placeholder {*}
     * for structural equivalence detection.
     */
    public static String canonicalizeTemplate(String normalizedPath) {
        if (normalizedPath == null || normalizedPath.indexOf('{') == -1) {
            return normalizedPath;
        }
        return URI_TEMPLATE_VAR.matcher(normalizedPath).replaceAll("{*}");
    }

    /**
     * Combines a DispatcherServlet <url-pattern> prefix (e.g. /api/*) or extension (e.g. *.do)
     * with a handler path (/users) to produce the effective servlet-container URL:
     * - /api/* + /users -> /api/users
     * - *.do   + /users -> /users.do (prevents false cross-servlet collision between *.do and *.api)
     * - / or /* -> /users
     */
    public static String applyServletPatternPrefix(String servletUrlPattern, String handlerPath) {
        if (servletUrlPattern == null || servletUrlPattern.isEmpty()
                || "/".equals(servletUrlPattern) || "/*".equals(servletUrlPattern)) {
            return handlerPath;
        }
        if (servletUrlPattern.startsWith("*.")) {
            String ext = servletUrlPattern.substring(1); // ".do"
            if (handlerPath.endsWith(ext) || hasExtension(handlerPath) || handlerPath.endsWith("/")) {
                return handlerPath;
            }
            return handlerPath + ext;
        }
        String prefix = servletUrlPattern;
        if (prefix.endsWith("/*")) {
            prefix = prefix.substring(0, prefix.length() - 2);
        } else if (prefix.endsWith("/")) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        if (prefix.isEmpty()) {
            return handlerPath;
        }
        // Avoid doubling prefix if handlerPath already starts with prefix
        if (handlerPath.equals(prefix) || handlerPath.startsWith(prefix + "/")) {
            return handlerPath;
        }
        return normalize(prefix + (handlerPath.startsWith("/") ? handlerPath : "/" + handlerPath));
    }

    /**
     * Checks if raw URL pattern has obvious syntax problems (whitespace, control chars, unbalanced braces).
     * Returns a human-readable problem description, or null if valid.
     */
    public static String findMalformedReason(String rawPath) {
        if (rawPath == null) {
            return null;
        }
        String trimmed = rawPath.trim();
        if (trimmed.isEmpty()) {
            return null; // Handled separately as empty mapping path (M002)
        }
        int braceDepth = 0;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c)) {
                return "URL pattern contains whitespace: \"" + rawPath + "\"";
            }
            if (c < 0x20 || c == 0x7F) {
                return "URL pattern contains control character: \"" + rawPath + "\"";
            }
            if (c == '{') {
                braceDepth++;
            } else if (c == '}') {
                braceDepth--;
                if (braceDepth < 0) {
                    return "URL pattern has unmatched closing brace '}': \"" + rawPath + "\"";
                }
            }
        }
        if (braceDepth != 0) {
            return "URL pattern has unclosed brace '{': \"" + rawPath + "\"";
        }
        if (trimmed.contains("//")) {
            return "URL pattern contains duplicate slashes '//': \"" + rawPath + "\"";
        }
        return null;
    }

    public static boolean hasWildcard(String path) {
        return path != null && (path.indexOf('*') != -1 || path.indexOf('?') != -1);
    }

    /**
     * Detects genuinely ambiguous Ant wildcard patterns where BOTH patterns contain wildcards,
     * neither is strictly a literal subset of the other, and there exists at least one concrete URL
     * matching both (e.g., "/api/* /detail" vs "/api/order/*").
     */
    public static boolean areAmbiguousWildcardPatterns(String p1, String p2) {
        if (p1 == null || p2 == null || p1.equals(p2)) {
            return false;
        }
        if (!hasWildcard(p1) || !hasWildcard(p2)) {
            return false;
        }
        String[] segs1 = splitSegments(stripTrailingSlash(p1));
        String[] segs2 = splitSegments(stripTrailingSlash(p2));

        // Handle ** patterns: if both contain **, check overlapping literal prefixes
        boolean hasDouble1 = containsDoubleStar(segs1);
        boolean hasDouble2 = containsDoubleStar(segs2);
        if (hasDouble1 && hasDouble2) {
            int minPrefix = Math.min(indexOfDoubleStar(segs1), indexOfDoubleStar(segs2));
            for (int i = 0; i < minPrefix; i++) {
                if (!segmentsCanIntersect(segs1[i], segs2[i])) {
                    return false;
                }
            }
            return true;
        }
        if (hasDouble1 || hasDouble2) {
            // One has ** and the other has single-segment wildcard (* or ?)
            String[] withDouble = hasDouble1 ? segs1 : segs2;
            String[] other = hasDouble1 ? segs2 : segs1;
            int dblIdx = indexOfDoubleStar(withDouble);
            if (other.length < dblIdx) {
                return false;
            }
            for (int i = 0; i < dblIdx; i++) {
                if (!segmentsCanIntersect(withDouble[i], other[i])) {
                    return false;
                }
            }
            return true;
        }

        // Neither has **: segment counts must match and each segment pair must intersect
        if (segs1.length != segs2.length) {
            return false;
        }
        boolean p1MoreSpecificSomewhere = false;
        boolean p2MoreSpecificSomewhere = false;
        for (int i = 0; i < segs1.length; i++) {
            String s1 = segs1[i];
            String s2 = segs2[i];
            if (!segmentsCanIntersect(s1, s2)) {
                return false;
            }
            boolean w1 = hasWildcard(s1);
            boolean w2 = hasWildcard(s2);
            if (!w1 && w2) {
                p1MoreSpecificSomewhere = true;
            } else if (w1 && !w2) {
                p2MoreSpecificSomewhere = true;
            }
        }
        // Ambiguous if they cross (each more specific in a different segment) or have identical wildcard positions
        return (p1MoreSpecificSomewhere && p2MoreSpecificSomewhere)
                || (!p1MoreSpecificSomewhere && !p2MoreSpecificSomewhere);
    }

    private static String[] splitSegments(String path) {
        List<String> out = new ArrayList<String>();
        for (String part : path.split("/")) {
            if (!part.isEmpty()) {
                out.add(part);
            }
        }
        return out.toArray(new String[0]);
    }

    private static boolean containsDoubleStar(String[] segs) {
        for (String s : segs) {
            if ("**".equals(s)) {
                return true;
            }
        }
        return false;
    }

    private static int indexOfDoubleStar(String[] segs) {
        for (int i = 0; i < segs.length; i++) {
            if ("**".equals(segs[i])) {
                return i;
            }
        }
        return -1;
    }

    private static boolean segmentsCanIntersect(String s1, String s2) {
        if (s1.equals(s2) || "*".equals(s1) || "*".equals(s2)) {
            return true;
        }
        boolean w1 = hasWildcard(s1);
        boolean w2 = hasWildcard(s2);
        if (!w1 && !w2) {
            return s1.equals(s2);
        }
        if (w1 && !w2) {
            return MATCHER.match("/" + s1, "/" + s2);
        }
        if (!w1 && w2) {
            return MATCHER.match("/" + s2, "/" + s1);
        }
        // Both have partial wildcards (e.g., foo* and *bar): check compatible literal prefix/suffix
        String p1 = literalPrefix(s1);
        String p2 = literalPrefix(s2);
        int minPre = Math.min(p1.length(), p2.length());
        if (!p1.substring(0, minPre).equals(p2.substring(0, minPre))) {
            return false;
        }
        String suf1 = literalSuffix(s1);
        String suf2 = literalSuffix(s2);
        int minSuf = Math.min(suf1.length(), suf2.length());
        return suf1.substring(suf1.length() - minSuf).equals(suf2.substring(suf2.length() - minSuf));
    }

    private static String literalPrefix(String s) {
        int idx = 0;
        while (idx < s.length() && s.charAt(idx) != '*' && s.charAt(idx) != '?') {
            idx++;
        }
        return s.substring(0, idx);
    }

    private static String literalSuffix(String s) {
        int idx = s.length() - 1;
        while (idx >= 0 && s.charAt(idx) != '*' && s.charAt(idx) != '?') {
            idx--;
        }
        return s.substring(idx + 1);
    }
}
