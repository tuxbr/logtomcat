package br.isgh.logtomcat.logs;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Conexoes abertas com agentes (stream e download). Quando o contexto comeca a fechar, fecha todas: as tarefas
 * de copia terminam na hora e o desligamento gracioso do Tomcat nao espera o timeout (que, com um stream SSE
 * aberto, estouraria o prazo do SIGTERM do Docker).
 */
@Component
public class OpenStreams {
    private final Set<InputStream> open = ConcurrentHashMap.newKeySet();
    private volatile boolean closing;

    /** Registra o stream; se o desligamento ja comecou, fecha na hora. */
    void register(InputStream in) {
        open.add(in);
        if (closing) {
            closeAll();
        }
    }

    void unregister(InputStream in) {
        open.remove(in);
    }

    @EventListener
    void onClose(ContextClosedEvent event) {
        closing = true;
        closeAll();
    }

    private void closeAll() {
        for (InputStream in : open) {
            try {
                in.close();
            } catch (IOException ignored) {
                // conexao com o agente ja encerrada
            }
        }
        open.clear();
    }
}
