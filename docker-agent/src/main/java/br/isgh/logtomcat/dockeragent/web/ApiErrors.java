package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.docker.LogDriverUnsupportedException;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Converte erros em {"error":CODE} com o status correspondente. */
@RestControllerAdvice
public class ApiErrors {

    @ExceptionHandler(AgentError.class)
    ResponseEntity<Map<String, String>> agentError(AgentError e) {
        return body(e.status(), e.code());
    }

    @ExceptionHandler(LogDriverUnsupportedException.class)
    ResponseEntity<Map<String, String>> logDriver(LogDriverUnsupportedException e) {
        return body(503, "LOG_DRIVER_UNSUPPORTED");
    }

    private static ResponseEntity<Map<String, String>> body(int status, String code) {
        return ResponseEntity.status(HttpStatusCode.valueOf(status))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("error", code));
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
