package br.isgh.logtomcat.dockeragent.web;

/** Erro de API com status HTTP e codigo estavel; vira {"error":code}. */
public class AgentError extends RuntimeException {

    private final int status;
    private final String code;

    public AgentError(int status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }
}
