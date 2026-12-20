package br.isgh.logtomcat.profile;

import org.springframework.http.HttpStatus;

/** Erro de regra da API de perfis; vira {@code {"error": code}} com o status indicado e desfaz a transacao. */
public class ProfileException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final HttpStatus status;
    private final String code;

    public ProfileException(HttpStatus status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    public HttpStatus status() { return status; }
    public String code() { return code; }
}
