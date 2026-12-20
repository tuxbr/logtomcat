package br.isgh.logtomcat.dockeragent.docker;

/** O Docker recusou ler o log (driver de log sem suporte a leitura). */
public class LogDriverUnsupportedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public LogDriverUnsupportedException(String message) {
        super(message);
    }

    public LogDriverUnsupportedException(String message, Throwable cause) {
        super(message, cause);
    }
}
