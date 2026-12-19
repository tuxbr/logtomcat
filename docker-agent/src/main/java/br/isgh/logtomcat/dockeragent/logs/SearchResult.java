package br.isgh.logtomcat.dockeragent.logs;

import java.util.List;

/** Resultado da busca; truncated indica que ha mais do que foi devolvido ou varrido. */
public record SearchResult(List<LogEntry> entries, boolean truncated) {}
