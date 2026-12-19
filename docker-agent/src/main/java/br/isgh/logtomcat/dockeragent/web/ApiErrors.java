package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.docker.LogDriverUnsupportedException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Converte erros em {"error":CODE} com o status correspondente. */
@RestControllerAdvice
public class ApiErrors {

    private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(AgentError.class)
    ResponseEntity<Map<String, String>> agentError(AgentError e) {
        return body(e.status(), e.code(), e.detail());
    }

    @ExceptionHandler(LogDriverUnsupportedException.class)
    ResponseEntity<Map<String, String>> logDriver(LogDriverUnsupportedException e) {
        return body(503, "LOG_DRIVER_UNSUPPORTED", null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<Map<String, String>> noRoute(NoResourceFoundException e) {
        return body(404, "NOT_FOUND", null);
    }

    /** Nunca deixa stack trace chegar ao cliente. */
    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, String>> internal(Exception e) {
        if (e instanceof ErrorResponse er) {
            // erros do proprio Spring MVC (metodo nao suportado etc.) mantem o status
            int status = er.getStatusCode().value();
            return body(status, status == 405 ? "METHOD_NOT_ALLOWED" : "BAD_REQUEST", null);
        }
        LOG.warn("logagent: falha inesperada", e);
        return body(500, "INTERNAL", null);
    }

    private static ResponseEntity<Map<String, String>> body(int status, String code, String detail) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("error", code);
        if (detail != null) {
            map.put("message", detail);
        }
        return ResponseEntity.status(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body(map);
    }

    /** Para filtros, que rodam antes do controller advice. */
    static void write(HttpServletResponse resp, int status, String code) throws IOException {
        byte[] bytes = ("{\"error\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8);
        resp.setStatus(status);
        resp.setContentType("application/json;charset=UTF-8");
        resp.setContentLength(bytes.length);
        resp.getOutputStream().write(bytes);
    }
}
