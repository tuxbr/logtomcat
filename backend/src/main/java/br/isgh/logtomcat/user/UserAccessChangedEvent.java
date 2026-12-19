package br.isgh.logtomcat.user;

/**
 * Acesso do usuario revogado ou alterado (desativado, papel trocado, senha redefinida). A sessao ja e revalidada na
 * proxima requisicao; quem mantem conexoes longas (streams ao vivo) escuta este evento para encerra-las na hora.
 */
public record UserAccessChangedEvent(String username) {}
