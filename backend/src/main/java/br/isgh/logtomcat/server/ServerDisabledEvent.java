package br.isgh.logtomcat.server;

/** Publicado quando um servidor e desativado: as conexoes abertas com ele devem ser fechadas. */
public record ServerDisabledEvent(Long serverId) {}
