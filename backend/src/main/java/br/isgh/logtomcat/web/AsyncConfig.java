package br.isgh.logtomcat.web;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Executor proprio para o async do MVC (stream e download): uma thread virtual por transferencia, com limite
 * explicito de concorrencia (logsmonitor.stream.max-concurrent). Sem fila e sem bloqueio: quando o limite e
 * atingido a submissao e rejeitada na hora (o controller responde 503 BUSY). Nao e exposto como bean para nao
 * desligar o applicationTaskExecutor padrao do Boot.
 */
@Configuration
public class AsyncConfig implements WebMvcConfigurer, DisposableBean {
    private final ExecutorService threads = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("log-proxy-", 0).factory());
    private final Semaphore permits;
    private final TaskExecutorAdapter executor;

    public AsyncConfig(@Value("${logsmonitor.stream.max-concurrent:200}") int maxConcurrent) {
        this.permits = new Semaphore(maxConcurrent);
        this.executor = new TaskExecutorAdapter(command -> {
            if (!permits.tryAcquire()) {
                throw new RejectedExecutionException("Limite de streams simultaneos atingido");
            }
            try {
                threads.execute(() -> {
                    try {
                        command.run();
                    } finally {
                        permits.release();
                    }
                });
            } catch (RuntimeException e) {
                permits.release();
                throw e;
            }
        });
    }

    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        configurer.setTaskExecutor(executor);
        configurer.setDefaultTimeout(-1);
    }

    @Override
    public void destroy() {
        threads.shutdownNow();
    }
}
