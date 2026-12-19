package br.isgh.logtomcat.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Passagem de bastao entre a thread do Tomcat e a tarefa async de streaming. O flush do Spring so chama
 * flushBuffer (efetiva a resposta) se o corpo ja foi usado, entao quem efetiva a resposta e a primeira escrita da
 * tarefa async, que roda em paralelo com a thread do Tomcat ainda saindo da cadeia de filtros (o Spring Security
 * escreve cabecalhos no finally do HeaderWriterFilter). As duas mexendo nos cabecalhos da mesma resposta corrompem
 * a lista do Tomcat (NPE intermitente). Isso ja valia no Spring 6.2 (o flush() e identico); as threads virtuais
 * apenas deixaram a corrida frequente. A tarefa espera aqui ate a requisicao sair de todos os filtros.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AsyncHandoffFilter extends OncePerRequestFilter {
    private static final String ATTR = AsyncHandoffFilter.class.getName() + ".done";

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        CountDownLatch done = new CountDownLatch(1);
        req.setAttribute(ATTR, done);
        try {
            chain.doFilter(req, res);
        } finally {
            done.countDown();
        }
    }

    /** Chamado pela tarefa async antes de tocar na resposta. Sem filtro (ex.: teste isolado), segue direto. */
    public static void awaitRequestThread(HttpServletRequest req) {
        if (req.getAttribute(ATTR) instanceof CountDownLatch done) {
            try {
                done.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
