package br.isgh.logtomcat.web;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.config.annotation.AsyncSupportConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Executor proprio para o async do MVC (stream e download): cada stream ao vivo prende uma thread a vida toda.
 * Sem fila: quando lota, a submissao e rejeitada na hora (o controller responde 503 BUSY) em vez de enfileirar
 * para sempre. Nao e exposto como bean para nao desligar o applicationTaskExecutor padrao do Boot.
 */
@Configuration
public class AsyncConfig implements WebMvcConfigurer, DisposableBean {
    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

    public AsyncConfig(@Value("${logtomcat.async.core-threads:16}") int core,
                       @Value("${logtomcat.async.max-threads:200}") int max) {
        executor.setCorePoolSize(core);
        executor.setMaxPoolSize(max);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("log-proxy-");
        executor.initialize();
    }

    @Override
    public void configureAsyncSupport(AsyncSupportConfigurer configurer) {
        configurer.setTaskExecutor(executor);
        configurer.setDefaultTimeout(-1);
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
