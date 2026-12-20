package br.isgh.logtomcat.dockeragent.config;

/**
 * Nome exato ou mascara de LOGAGENT_EXCLUDE: {@code *} casa qualquer sequencia (inclusive vazia) e {@code ?} um
 * caractere. Ex.: {@code pgadmin*} esconde {@code pgadmin_pgadmin.1.a53hw1n}. Diferencia maiusculas. Mesma regra
 * dos containers ocultos nos grupos do painel.
 */
final class NameMask {
    private NameMask() {}

    /** Casamento guloso com retrocesso so ao ultimo '*': linear na pratica, sem regex. */
    static boolean matches(String pattern, String name) {
        if (pattern.indexOf('*') < 0 && pattern.indexOf('?') < 0) return pattern.equals(name);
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
