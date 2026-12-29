package com.validator.spring25.context;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Spring-compatible Ant-style path matcher supporting '?', '*', '**' and Spring combine() semantics.
 */
public final class AntPathMatcher {

    private final String pathSeparator;

    public AntPathMatcher() {
        this("/");
    }

    public AntPathMatcher(String pathSeparator) {
        this.pathSeparator = pathSeparator;
    }

    public boolean isPattern(String path) {
        if (path == null) {
            return false;
        }
        return path.indexOf('*') != -1 || path.indexOf('?') != -1;
    }

    public boolean match(String pattern, String path) {
        return doMatch(pattern, path, true);
    }

    public boolean matchStart(String pattern, String path) {
        return doMatch(pattern, path, false);
    }

    private boolean doMatch(String pattern, String path, boolean fullMatch) {
        if (path == null || pattern == null) {
            return false;
        }
        if (path.startsWith(pathSeparator) != pattern.startsWith(pathSeparator)) {
            return false;
        }

        String[] pattDirs = tokenizePath(pattern);
        String[] pathDirs = tokenizePath(path);

        int pattIdxStart = 0;
        int pattIdxEnd = pattDirs.length - 1;
        int pathIdxStart = 0;
        int pathIdxEnd = pathDirs.length - 1;

        while (pattIdxStart <= pattIdxEnd && pathIdxStart <= pathIdxEnd) {
            String pattDir = pattDirs[pattIdxStart];
            if ("**".equals(pattDir)) {
                break;
            }
            if (!matchStrings(pattDir, pathDirs[pathIdxStart])) {
                return false;
            }
            pattIdxStart++;
            pathIdxStart++;
        }

        if (pathIdxStart > pathIdxEnd) {
            if (pattIdxStart > pattIdxEnd) {
                return pattern.endsWith(pathSeparator) == path.endsWith(pathSeparator);
            }
            if (!fullMatch) {
                return true;
            }
            if (pattIdxStart == pattIdxEnd && "*".equals(pattDirs[pattIdxStart]) && path.endsWith(pathSeparator)) {
                return true;
            }
            for (int i = pattIdxStart; i <= pattIdxEnd; i++) {
                if (!"**".equals(pattDirs[i])) {
                    return false;
                }
            }
            return true;
        } else if (pattIdxStart > pattIdxEnd) {
            return false;
        } else if (!fullMatch && "**".equals(pattDirs[pattIdxStart])) {
            return true;
        }

        while (pattIdxStart <= pattIdxEnd && pathIdxStart <= pathIdxEnd) {
            String pattDir = pattDirs[pattIdxEnd];
            if ("**".equals(pattDir)) {
                break;
            }
            if (!matchStrings(pattDir, pathDirs[pathIdxEnd])) {
                return false;
            }
            pattIdxEnd--;
            pathIdxEnd--;
        }
        if (pathIdxStart > pathIdxEnd) {
            for (int i = pattIdxStart; i <= pattIdxEnd; i++) {
                if (!"**".equals(pattDirs[i])) {
                    return false;
                }
            }
            return true;
        }

        while (pattIdxStart != pattIdxEnd && pathIdxStart <= pathIdxEnd) {
            int patIdxTmp = -1;
            for (int i = pattIdxStart + 1; i <= pattIdxEnd; i++) {
                if ("**".equals(pattDirs[i])) {
                    patIdxTmp = i;
                    break;
                }
            }
            if (patIdxTmp == pattIdxStart + 1) {
                pattIdxStart++;
                continue;
            }
            int patLength = patIdxTmp - pattIdxStart - 1;
            int strLength = pathIdxEnd - pathIdxStart + 1;
            int foundIdx = -1;

            strLoop:
            for (int i = 0; i <= strLength - patLength; i++) {
                for (int j = 0; j < patLength; j++) {
                    String subPat = pattDirs[pattIdxStart + j + 1];
                    String subStr = pathDirs[pathIdxStart + i + j];
                    if (!matchStrings(subPat, subStr)) {
                        continue strLoop;
                    }
                }
                foundIdx = pathIdxStart + i;
                break;
            }

            if (foundIdx == -1) {
                return false;
            }

            pattIdxStart = patIdxTmp;
            pathIdxStart = foundIdx + patLength;
        }

        for (int i = pattIdxStart; i <= pattIdxEnd; i++) {
            if (!"**".equals(pattDirs[i])) {
                return false;
            }
        }
        return true;
    }

    private String[] tokenizePath(String path) {
        List<String> tokens = new ArrayList<String>();
        int start = 0;
        int sepLen = pathSeparator.length();
        while (start < path.length()) {
            int idx = path.indexOf(pathSeparator, start);
            if (idx == -1) {
                String token = path.substring(start).trim();
                if (!token.isEmpty()) {
                    tokens.add(token);
                }
                break;
            }
            String token = path.substring(start, idx).trim();
            if (!token.isEmpty()) {
                tokens.add(token);
            }
            start = idx + sepLen;
        }
        return tokens.toArray(new String[0]);
    }

    private boolean matchStrings(String pattern, String str) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '*') {
                regex.append(".*");
            } else if (c == '?') {
                regex.append('.');
            } else if ("\\[]{}()^$+|.".indexOf(c) != -1) {
                regex.append('\\').append(c);
            } else {
                regex.append(c);
            }
        }
        return Pattern.matches(regex.toString(), str);
    }

    /**
     * Combines class-level and method-level patterns following Spring AntPathMatcher.combine() semantics.
     */
    public String combine(String pattern1, String pattern2) {
        boolean p1Empty = pattern1 == null || pattern1.isEmpty();
        boolean p2Empty = pattern2 == null || pattern2.isEmpty();
        if (p1Empty && p2Empty) {
            return "";
        }
        if (p1Empty) {
            return pattern2;
        }
        if (p2Empty) {
            return pattern1;
        }

        boolean pattern1ContainsUriVar = pattern1.indexOf('{') != -1;
        if (!pattern1.equals(pattern2) && !pattern1ContainsUriVar && match(pattern1, pattern2)) {
            return pattern2;
        }

        if (pattern1.endsWith("/*")) {
            return concat(pattern1.substring(0, pattern1.length() - 2), pattern2);
        }

        if (pattern1.endsWith("/**")) {
            return concat(pattern1, pattern2);
        }

        int starDotPos1 = pattern1.indexOf("*.");
        if (pattern1ContainsUriVar || starDotPos1 == -1 || ".".equals(pathSeparator)) {
            return concat(pattern1, pattern2);
        }

        String ext1 = pattern1.substring(starDotPos1 + 1);
        int dotPos2 = pattern2.indexOf('.');
        String file2 = (dotPos2 == -1 ? pattern2 : pattern2.substring(0, dotPos2));
        String ext2 = (dotPos2 == -1 ? "" : pattern2.substring(dotPos2));
        boolean ext1All = (".*".equals(ext1) || ext1.isEmpty());
        boolean ext2All = (".*".equals(ext2) || ext2.isEmpty());
        if (!ext1All && !ext2All) {
            return concat(pattern1, pattern2);
        }
        String ext = (ext1All ? ext2 : ext1);
        return file2 + ext;
    }

    public String concat(String path1, String path2) {
        boolean path1EndsWithSep = path1.endsWith(pathSeparator);
        boolean path2StartsWithSep = path2.startsWith(pathSeparator);
        if (path1EndsWithSep && path2StartsWithSep) {
            return path1 + path2.substring(pathSeparator.length());
        } else if (path1EndsWithSep || path2StartsWithSep) {
            return path1 + path2;
        } else {
            return path1 + pathSeparator + path2;
        }
    }
}
