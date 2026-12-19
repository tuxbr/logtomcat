package br.isgh.logtomcat.dockeragent.docker;

import java.time.Duration;

public interface LogSubscription extends AutoCloseable {

    boolean awaitCompletion(Duration timeout) throws InterruptedException;

    boolean isFinished();

    @Override
    void close();
}
