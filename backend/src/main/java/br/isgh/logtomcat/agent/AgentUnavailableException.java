package br.isgh.logtomcat.agent;

public class AgentUnavailableException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public AgentUnavailableException(String message) { super(message); }
    public AgentUnavailableException(String message, Throwable cause) { super(message, cause); }
}
