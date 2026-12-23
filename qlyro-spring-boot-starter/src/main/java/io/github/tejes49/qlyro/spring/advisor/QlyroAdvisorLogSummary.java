package io.github.tejes49.qlyro.spring.advisor;

import io.github.tejes49.qlyro.core.advisor.Suggestion;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Logs a one-line summary of the advisor's suggestions at INFO every
 * {@code qlyro.advisor.log-interval}, on a daemon thread. Off unless the interval is set.
 */
public class QlyroAdvisorLogSummary implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(QlyroAdvisorLogSummary.class);

    private final QlyroAdvisor advisor;
    private final Duration interval;
    private @Nullable ScheduledExecutorService scheduler;

    /**
     * Creates the summary logger.
     *
     * @param advisor the advisor
     * @param interval how often to log, positive
     */
    public QlyroAdvisorLogSummary(QlyroAdvisor advisor, Duration interval) {
        if (interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("qlyro.advisor.log-interval must be positive, got " + interval);
        }
        this.advisor = advisor;
        this.interval = interval;
    }

    /**
     * Returns the summary line that is logged.
     *
     * @return the summary
     */
    public String summary() {
        List<Suggestion> suggestions = advisor.suggestions();
        List<Suggestion> changes =
                suggestions.stream().filter(Suggestion::changesSize).toList();
        String head = "QLYRO advisor: " + advisor.recorder().operations() + " operations observed, "
                + suggestions.size() + " list fields tracked";
        if (changes.isEmpty()) {
            return head + ", no @listSize changes suggested";
        }
        return head + ", suggested: "
                + changes.stream()
                        .map(s -> s.coordinate() + " " + s.currentSize() + " -> " + s.suggestedSize()
                                + (s.flags().isEmpty()
                                        ? ""
                                        : " "
                                                + s.flags().stream()
                                                        .map(Enum::name)
                                                        .sorted()
                                                        .collect(Collectors.joining(","))))
                        .collect(Collectors.joining("; "))
                + " (see /actuator/qlyro/sdl)";
    }

    private void log() {
        try {
            LOG.info(summary());
        } catch (RuntimeException e) {
            LOG.debug("QLYRO advisor summary failed", e);
        }
    }

    @Override
    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "qlyro-advisor-log");
            thread.setDaemon(true);
            return thread;
        });
        long millis = Math.max(1, interval.toMillis());
        executor.scheduleAtFixedRate(this::log, millis, millis, TimeUnit.MILLISECONDS);
        scheduler = executor;
    }

    @Override
    public synchronized void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return scheduler != null;
    }
}
