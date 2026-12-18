package br.isgh.logtomcat.agent;

public class TokenDecryptException extends AgentUnavailableException {
    public TokenDecryptException(Throwable cause) { super("Token nao pode ser decifrado", cause); }
}
