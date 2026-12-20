package br.isgh.logtomcat.group;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Container de um servidor oculto aos membros de um grupo. Sem linhas, o grupo ve todos os containers. */
@Embeddable
public record GroupServerFile(@Column(name = "server_id", nullable = false) Long serverId,
                              @Column(name = "file", nullable = false, length = 100) String file) {}
