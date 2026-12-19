package br.isgh.logtomcat.server;

/** Publicado depois que um servidor e excluido. */
public record ServerDeletedEvent(Long serverId) {}
