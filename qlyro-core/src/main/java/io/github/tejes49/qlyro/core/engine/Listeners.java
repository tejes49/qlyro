package io.github.tejes49.qlyro.core.engine;

import io.github.tejes49.qlyro.core.event.QlyroListener;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Calls listeners so that none can affect a request: an exception is caught, reported to
 * {@code warning} the first time a listener class fails, and logged at DEBUG afterwards.
 */
final class Listeners {

    private static final Logger LOG = LoggerFactory.getLogger(QlyroInstrumentation.class);

    /** The default warning: one WARN line with the stack trace. */
    static final BiConsumer<QlyroListener, Exception> LOG_WARNING = (listener, e) -> LOG.warn(
            "QLYRO listener {} threw an exception; the request is not affected. Later failures of this "
                    + "listener class are logged at DEBUG.",
            listener.getClass().getName(),
            e);

    private final List<QlyroListener> listeners;
    private final BiConsumer<QlyroListener, Exception> warning;
    private final Set<Class<?>> warned = ConcurrentHashMap.newKeySet();

    Listeners(List<QlyroListener> listeners, BiConsumer<QlyroListener, Exception> warning) {
        this.listeners = List.copyOf(listeners);
        this.warning = warning;
    }

    void notify(Consumer<QlyroListener> call) {
        for (QlyroListener listener : listeners) {
            try {
                call.accept(listener);
            } catch (Exception e) {
                if (warned.add(listener.getClass())) {
                    warning.accept(listener, e);
                } else {
                    LOG.debug(
                            "QLYRO listener {} threw an exception",
                            listener.getClass().getName(),
                            e);
                }
            }
        }
    }
}
