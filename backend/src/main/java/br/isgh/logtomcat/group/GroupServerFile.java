package br.isgh.logtomcat.group;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Arquivo (ou container) de um servidor liberado a um grupo. Sem linhas, o vinculo vale para todos. */
@Embeddable
public record GroupServerFile(@Column(name = "server_id", nullable = false) Long serverId,
                              @Column(name = "file", nullable = false, length = 100) String file) {}
