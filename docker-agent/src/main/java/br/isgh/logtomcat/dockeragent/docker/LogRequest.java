package br.isgh.logtomcat.dockeragent.docker;

import java.time.Instant;

/** Pedido de logs; o gateway sempre pede timestamps, stdout e stderr. */
public record LogRequest(Integer tail, Instant since, Instant until, boolean follow) {
}
