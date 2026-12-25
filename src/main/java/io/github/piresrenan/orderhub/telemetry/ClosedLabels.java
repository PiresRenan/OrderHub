package io.github.piresrenan.orderhub.telemetry;

import java.util.Set;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.config.MeterFilter;

/**
 * The closed list of metric labels, for the meters of the application and of the framework. A label outside the list
 * is discarded, and a request method outside the standard ones gets one fixed value.
 */
final class ClosedLabels implements MeterFilter {

    private static final Set<String> KEYS = Set.of(
            // Labels of the application.
            "dataset", "decision", "outcome", "permission", "persona", "reason", "result",
            // Labels of the framework with a bounded set of values; uri is the route template.
            "action", "area", "cause", "error", "exception", "gc", "id", "level", "method", "name", "pool", "state",
            "status", "uri");

    private static final Set<String> METHODS =
            Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "TRACE");

    @Override
    public Meter.Id map(Meter.Id id) {
        var kept = id.getTagsAsIterable();
        var tags = Tags.empty();
        for (var tag : kept) {
            if (KEYS.contains(tag.getKey())) {
                tags = tags.and(tag.getKey().equals("method") && !METHODS.contains(tag.getValue())
                        ? Tag.of("method", "OTHER") : tag);
            }
        }
        return id.replaceTags(tags);
    }
}
