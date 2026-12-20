package br.isgh.logtomcat.group;

import java.util.Collection;

/**
 * Nome de container oculto, exato ou mascara: {@code *} casa qualquer sequencia (inclusive vazia) e {@code ?} um
 * caractere. Ex.: {@code pgadmin*} oculta {@code pgadmin_pgadmin.1.a53hw1n}. Diferencia maiusculas.
 */
final class FileMask {
    private FileMask() {}

    static boolean isMask(String pattern) {
        return pattern.indexOf('*') >= 0 || pattern.indexOf('?') >= 0;
    }

    static boolean anyMatches(Collection<String> patterns, String name) {
        for (String p : patterns) {
            if (matches(p, name)) return true;
        }
        return false;
    }

    /** Casamento guloso com retrocesso so ao ultimo '*': linear na pratica, sem regex. */
    static boolean matches(String pattern, String name) {
        if (!isMask(pattern)) return pattern.equals(name);
        int p = 0, n = 0, star = -1, mark = 0;
        while (n < name.length()) {
            if (p < pattern.length() && (pattern.charAt(p) == '?' || pattern.charAt(p) == name.charAt(n))) {
                p++;
                n++;
            } else if (p < pattern.length() && pattern.charAt(p) == '*') {
                star = p++;
                mark = n;
            } else if (star >= 0) {
                p = star + 1;
                n = ++mark;
            } else {
                return false;
            }
        }
        while (p < pattern.length() && pattern.charAt(p) == '*') p++;
        return p == pattern.length();
    }
}
