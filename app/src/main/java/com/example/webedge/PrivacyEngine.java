package com.example.webedge;

import java.io.*;
import java.net.IDN;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Summit Lab's pinned, third-party-only EasyPrivacy subset. Read-only after publication. */
final class PrivacyEngine {
    enum Verdict { ALLOW, SAME_SITE, EXCEPTION, UNKNOWN_TYPE, NO_CONTEXT, BLOCK }

    private final Set<String> domains = new HashSet<>(65536);
    private final Map<String,List<Filter>> indexed = new HashMap<>();
    private final List<Filter> extraAllows = new ArrayList<>();

    PrivacyEngine(InputStream stream) throws IOException {
        int total = 0, allows = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String row;
            while ((row = in.readLine()) != null) {
                total++;
                boolean allow = row.startsWith("@@");
                if (allow) { allows++; row = row.substring(2); }
                if (row.startsWith("||")) {
                    String pattern = row.substring(2);
                    int i = 0;
                    while (i < pattern.length() && "/^*$".indexOf(pattern.charAt(i)) < 0) i++;
                    if (i < pattern.length() && "/^".indexOf(pattern.charAt(i)) >= 0) {
                        String key = pattern.substring(0, i);
                        if (!allow && pattern.endsWith("^") && i == pattern.length()-1)
                            domains.add(key);
                        else indexed.computeIfAbsent(key, k -> new ArrayList<>())
                            .add(new Filter(pattern.substring(i), allow));
                        continue;
                    }
                }
                if (!allow) throw new IOException("Unindexed block rule");
                extraAllows.add(new Filter(row, true));
            }
        }
        if (total != 53202 || domains.size() != 47612 || allows != 576)
            throw new IOException("Incomplete EasyPrivacy snapshot");
    }

    static String host(String value) {
        if (value == null || value.length() > 254) return "";
        try {
            String h = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            if (h.endsWith(".")) h = h.substring(0, h.length()-1);
            return h.length() > 253 || h.endsWith(".") || h.indexOf('.') <= 0 ? "" : h;
        } catch (IllegalArgumentException e) { return ""; }
    }

    static boolean within(String name, String root) {
        return root != null && !root.isEmpty() && (name.equals(root) || name.endsWith("." + root));
    }

    private static boolean separator(char c) {
        return !(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || "_-.%".indexOf(c) >= 0);
    }

    // Anchored prefix, ABP separator and optional trailing end anchor. No runtime regex.
    static boolean match(String pattern, String text) {
        int i = 0, j = 0, star = -1, retry = 0;
        while (j < text.length()) {
            if (i == pattern.length()) return true;
            char token = pattern.charAt(i);
            if (token == '*') { star = ++i; retry = j; }
            else if (token == '^' ? separator(text.charAt(j)) : token != '|' && token == text.charAt(j)) {
                i++; j++;
            } else if (star >= 0) { i = star; j = ++retry; }
            else return false;
        }
        while (i < pattern.length() && "*^|".indexOf(pattern.charAt(i)) >= 0) i++;
        return i == pattern.length();
    }

    private static final class Filter {
        final boolean allow;
        final String pattern;
        final Set<String> types = new HashSet<>();
        final List<String> include = new ArrayList<>(), exclude = new ArrayList<>();
        Filter(String rule, boolean allow) {
            this.allow = allow;
            int split = rule.indexOf('$');
            pattern = split < 0 ? rule : rule.substring(0, split);
            if (split < 0) return;
            for (String option : rule.substring(split+1).split(",")) {
                if (!option.startsWith("domain=")) { types.add(option); continue; }
                for (String domain : option.substring(7).split("[|]")) {
                    if (domain.startsWith("~")) exclude.add(domain.substring(1));
                    else include.add(domain);
                }
            }
        }
        boolean applies(String top) {
            for (String d : exclude) if (within(top,d)) return false;
            if (include.isEmpty()) return true;
            for (String d : include) if (within(top,d)) return true;
            return false;
        }
    }

    // CONNECT can indicate only a possible filter, never an enforceable decision.
    boolean candidate(String raw) {
        String h = host(raw);
        while (h.contains(".")) {
            if (domains.contains(h)) return true;
            List<Filter> list = indexed.get(h);
            if (list != null) for (Filter f : list) if (!f.allow) return true;
            h = h.substring(h.indexOf('.')+1);
        }
        return false;
    }

    private boolean extraException(String top, String h, String tail) {
        for (Filter f : extraAllows) {
            if (!f.applies(top)) continue;
            if (f.pattern.startsWith("||")) {
                String pattern = f.pattern.substring(2);
                for (String suffix = h; suffix.contains("."); suffix = suffix.substring(suffix.indexOf('.')+1))
                    if (match(pattern, suffix + tail)) return true;
            } else if (f.pattern.startsWith("|")) {
                if (match(f.pattern.substring(1), "https://" + h + tail)) return true;
            } else if (tail.contains(f.pattern)) return true;
        }
        return false;
    }

    // Root is supplied by Summit PSL, never inferred from the last two labels.
    Verdict evaluate(String top, String root, String url, String type) {
        top = host(top);
        if (!within(top, root) || url == null || url.length() > 8192) return Verdict.NO_CONTEXT;
        URI uri;
        try { uri = URI.create(url); } catch (IllegalArgumentException invalid) { return Verdict.NO_CONTEXT; }
        String h = host(uri.getHost());
        if (h.isEmpty() || !"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo()!=null)
            return Verdict.NO_CONTEXT;
        if (within(h, root)) return Verdict.SAME_SITE;
        String tail = ((uri.getPort() == -1 ? "" : ":" + uri.getPort()) + uri.getRawPath()
            + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())).toLowerCase(Locale.ROOT);
        boolean block = false, unknown = false;
        for (String suffix = h; suffix.contains("."); suffix = suffix.substring(suffix.indexOf('.')+1)) {
            if (domains.contains(suffix)) block = true;
            List<Filter> list = indexed.get(suffix);
            if (list == null) continue;
            for (Filter f : list) {
                if (!match(f.pattern, tail) || !f.applies(top)) continue;
                if (f.allow) return Verdict.EXCEPTION;
                if (f.types.isEmpty() || f.types.contains(type)) block = true;
                else if (type == null) unknown = true;
            }
        }
        if (block && extraException(top,h,tail)) return Verdict.EXCEPTION;
        if (block) return Verdict.BLOCK;
        return unknown ? Verdict.UNKNOWN_TYPE : Verdict.ALLOW;
    }
}
