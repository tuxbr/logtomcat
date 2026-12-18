package br.isgh.logtomcat.agent.web;

import br.isgh.logtomcat.agent.LogEntry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.servlet.http.HttpServletResponse;

/** Serialização JSON compartilhada pelas respostas do agente. */
final class Json {

    static final ObjectMapper MAPPER = new ObjectMapper();
    static final String CONTENT_TYPE = "application/json;charset=UTF-8";
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");

    private Json() {
    }

    static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static void send(HttpServletResponse resp, int status, Object body) throws IOException {
        byte[] bytes = MAPPER.writeValueAsBytes(body);
        resp.setStatus(status);
        resp.setContentType(CONTENT_TYPE);
        resp.setContentLength(bytes.length);
        resp.getOutputStream().write(bytes);
    }

    static void error(HttpServletResponse resp, int status, String code) throws IOException {
        error(resp, status, code, null);
    }

    static void error(HttpServletResponse resp, int status, String code, String message) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        if (message != null) body.put("message", message);
        send(resp, status, body);
    }

    static List<Map<String, Object>> entries(List<LogEntry> entries) {
        List<Map<String, Object>> out = new ArrayList<>(entries.size());
        for (LogEntry e : entries) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("timestamp", e.getTimestamp() == null ? null : TIMESTAMP.format(e.getTimestamp()));
            m.put("level", e.getLevel());
            m.put("text", e.getText());
            out.add(m);
        }
        return out;
    }
}
