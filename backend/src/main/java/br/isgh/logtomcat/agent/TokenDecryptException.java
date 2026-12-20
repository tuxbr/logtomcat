package br.isgh.logtomcat.agent;

public class TokenDecryptException extends AgentUnavailableException {
    private static final long serialVersionUID = 1L;

    public TokenDecryptException(Throwable cause) { super("Token nao pode ser decifrado", cause); }
}
