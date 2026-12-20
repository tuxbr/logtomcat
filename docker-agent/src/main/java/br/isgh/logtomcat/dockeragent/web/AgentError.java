package br.isgh.logtomcat.dockeragent.web;

/** Erro de API com status HTTP e codigo estavel; vira {"error":code} (e "message" quando houver detalhe). */
public class AgentError extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final int status;
    private final String code;
    private final String detail;

    public AgentError(int status, String code) {
        this(status, code, null);
    }

    public AgentError(int status, String code, String detail) {
        super(code);
        this.status = status;
        this.code = code;
        this.detail = detail;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }
}
