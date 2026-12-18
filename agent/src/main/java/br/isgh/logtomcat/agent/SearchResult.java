package br.isgh.logtomcat.agent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Resultado da busca; truncated indica que havia mais resultados ou que um limite foi atingido. */
public final class SearchResult {

    private final List<LogEntry> entries;
    private final boolean truncated;

    public SearchResult(List<LogEntry> entries, boolean truncated) {
        this.entries = Collections.unmodifiableList(new ArrayList<LogEntry>(entries));
        this.truncated = truncated;
    }

    public List<LogEntry> getEntries() {
        return entries;
    }

    public boolean isTruncated() {
        return truncated;
    }
}
