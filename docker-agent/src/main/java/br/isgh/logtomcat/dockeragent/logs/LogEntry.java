package br.isgh.logtomcat.dockeragent.logs;

import java.time.LocalDateTime;

/** Entrada de log: pode ocupar varias linhas (ex.: stack trace). */
public record LogEntry(LocalDateTime timestamp, String level, String text) {}
