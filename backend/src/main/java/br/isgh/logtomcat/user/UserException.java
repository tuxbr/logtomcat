package br.isgh.logtomcat.user;

import org.springframework.http.HttpStatus;

/** Erro de regra da API de usuarios; vira {@code {"error": code}} com o status indicado e desfaz a transacao. */
public class UserException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final HttpStatus status;
    private final String code;

    public UserException(String code, HttpStatus status) {
        super(code);
        this.code = code;
        this.status = status;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
}
