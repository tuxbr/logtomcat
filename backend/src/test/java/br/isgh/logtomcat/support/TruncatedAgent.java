package br.isgh.logtomcat.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Agente que falha no meio da resposta: declara Content-Length maior que o corpo, envia o corpo e fecha o
 * socket. Socket cru porque o HttpServer do JDK nao derruba a conexao quando faltam bytes.
 */
public class TruncatedAgent implements AutoCloseable {
    private final ServerSocket server;

    public TruncatedAgent(long declaredLength, String body) {
        try {
            server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Thread t = new Thread(() -> serve(declaredLength, body), "truncated-agent");
        t.setDaemon(true);
        t.start();
    }

    public String baseUrl() { return "http://127.0.0.1:" + server.getLocalPort(); }

    private void serve(long declaredLength, String body) {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                readHeaders(s.getInputStream());
                OutputStream out = s.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: "
                        + declaredLength + "\r\n\r\n" + body).getBytes(StandardCharsets.UTF_8));
                out.flush();
            } catch (IOException e) {
                // servidor fechado ou cliente saiu
            }
        }
    }

    private static void readHeaders(InputStream in) throws IOException {
        int matched = 0;
        int b;
        byte[] end = {'\r', '\n', '\r', '\n'};
        while (matched < 4 && (b = in.read()) != -1) {
            matched = b == end[matched] ? matched + 1 : (b == '\r' ? 1 : 0);
        }
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException ignored) {
            // ja fechado
        }
    }
}
