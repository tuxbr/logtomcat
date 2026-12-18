package br.isgh.logtomcat.agent;

import java.time.LocalDateTime;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Critérios de busca: texto (literal ou regex) e intervalo de datas, ambos opcionais. */
public final class SearchQuery {

    private final String text;
    private final boolean regex;
    private final LocalDateTime from;
    private final LocalDateTime to;
    private final int limit;

    public SearchQuery(String text, boolean regex, LocalDateTime from, LocalDateTime to, int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit deve ser maior que zero");
        }
        this.text = text;
        this.regex = regex;
        this.from = from;
        this.to = to;
        this.limit = limit;
    }

    public String getText() {
        return text;
    }

    public boolean isRegex() {
        return regex;
    }

    public LocalDateTime getFrom() {
        return from;
    }

    public LocalDateTime getTo() {
        return to;
    }

    public int getLimit() {
        return limit;
    }

    /** Devolve null se não há texto; lança IllegalArgumentException se a regex for inválida. */
    public Pattern compile() {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return Pattern.compile(regex ? text : Pattern.quote(text), Pattern.CASE_INSENSITIVE);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("Regex inválida: " + e.getDescription(), e);
        }
    }
}
