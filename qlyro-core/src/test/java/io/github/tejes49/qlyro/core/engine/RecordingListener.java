package io.github.tejes49.qlyro.core.engine;

import io.github.tejes49.qlyro.core.event.EstimatedEvent;
import io.github.tejes49.qlyro.core.event.QlyroListener;
import io.github.tejes49.qlyro.core.event.RejectedEvent;
import io.github.tejes49.qlyro.core.event.ThrottledEvent;
import java.util.ArrayList;
import java.util.List;

/** Records every event in order. */
final class RecordingListener implements QlyroListener {

    final List<Object> events = new ArrayList<>();

    @Override
    public void onEstimated(EstimatedEvent event) {
        events.add(event);
    }

    @Override
    public void onRejected(RejectedEvent event) {
        events.add(event);
    }

    @Override
    public void onThrottled(ThrottledEvent event) {
        events.add(event);
    }

    @Override
    public void onCompleted(QlyroReport report) {
        events.add(report);
    }

    <T> List<T> of(Class<T> type) {
        return events.stream().filter(type::isInstance).map(type::cast).toList();
    }
}
