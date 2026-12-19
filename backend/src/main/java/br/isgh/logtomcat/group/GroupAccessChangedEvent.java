package br.isgh.logtomcat.group;

import java.util.Set;

/** Publicado quando mudam os servidores, as acoes ou os membros de um grupo; lista os usuarios afetados. */
public record GroupAccessChangedEvent(Set<String> usernames) {}
