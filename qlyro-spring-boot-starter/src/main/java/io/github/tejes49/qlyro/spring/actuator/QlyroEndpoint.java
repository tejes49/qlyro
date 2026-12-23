package io.github.tejes49.qlyro.spring.actuator;

import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.advisor.ListSizeRecorder;
import io.github.tejes49.qlyro.core.advisor.Suggestion;
import io.github.tejes49.qlyro.core.schema.LintFinding;
import io.github.tejes49.qlyro.spring.QlyroProperties;
import io.github.tejes49.qlyro.spring.QlyroSchemaLintRunner;
import io.github.tejes49.qlyro.spring.advisor.QlyroAdvisor;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.Selector;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * The {@code qlyro} actuator endpoint.
 *
 * <ul>
 *   <li>{@code GET /actuator/qlyro} — configuration summary, schema lint findings, and the 20
 *       coordinates with the largest estimate-versus-actual cost difference;
 *   <li>{@code GET /actuator/qlyro/advisor} — every observed list field with its percentiles and
 *       suggestion (JSON);
 *   <li>{@code GET /actuator/qlyro/sdl} — the suggested {@code @listSize} lines ({@code text/plain}).
 * </ul>
 *
 * <p>Not exposed by default: add {@code qlyro} to {@code management.endpoints.web.exposure.include}.
 */
@Endpoint(id = "qlyro")
public class QlyroEndpoint {

    /** How many coordinates the summary lists by cost difference. */
    public static final int TOP_COORDINATES = 20;

    private static final MimeType TEXT_PLAIN = MimeTypeUtils.TEXT_PLAIN;
    private static final MimeType JSON = MimeTypeUtils.APPLICATION_JSON;

    private final QlyroProperties properties;
    private final QlyroConfig config;
    private final @Nullable QlyroSchemaLintRunner lint;
    private final @Nullable QlyroAdvisor advisor;

    /**
     * Creates the endpoint.
     *
     * @param properties bound properties (budget and advisor settings)
     * @param config the core configuration
     * @param lint the lint runner, or {@code null}
     * @param advisor the advisor, or {@code null} unless {@code qlyro.advisor.enabled=true}
     */
    public QlyroEndpoint(
            QlyroProperties properties,
            QlyroConfig config,
            @Nullable QlyroSchemaLintRunner lint,
            @Nullable QlyroAdvisor advisor) {
        this.properties = properties;
        this.config = config;
        this.lint = lint;
        this.advisor = advisor;
    }

    /**
     * {@code GET /actuator/qlyro}: configuration, lint findings and the top coordinates by
     * estimate-versus-actual cost difference.
     *
     * @return the summary
     */
    @ReadOperation
    public Map<String, Object> summary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("config", configSummary());
        summary.put(
                "lint",
                lint == null
                        ? List.of()
                        : lint.findings().stream().map(QlyroEndpoint::finding).toList());
        QlyroAdvisor current = advisor;
        Map<String, Object> observed = new LinkedHashMap<>();
        observed.put("enabled", current != null);
        if (current != null) {
            ListSizeRecorder recorder = current.recorder();
            observed.put("operations", recorder.operations());
            observed.put("listFields", recorder.sizes().size());
            observed.put(
                    "suggestedChanges",
                    current.suggestions().stream()
                            .filter(Suggestion::changesSize)
                            .count());
        }
        summary.put("advisor", observed);
        summary.put("costDeltas", current == null ? List.of() : costDeltas(current.recorder()));
        return summary;
    }

    /**
     * {@code GET /actuator/qlyro/advisor} (JSON) or {@code GET /actuator/qlyro/sdl} (text).
     *
     * @param part {@code advisor} or {@code sdl}
     * @return the part, or 404 for anything else
     */
    @ReadOperation(produces = {"application/json", "text/plain"})
    public WebEndpointResponse<Object> part(@Selector String part) {
        return switch (part) {
            case "advisor" -> new WebEndpointResponse<>(advisorReport(), JSON);
            case "sdl" -> new WebEndpointResponse<>(sdl(), TEXT_PLAIN);
            default -> new WebEndpointResponse<>(WebEndpointResponse.STATUS_NOT_FOUND);
        };
    }

    /**
     * The advisor's report: settings and one entry per observed list field.
     *
     * @return the report
     */
    public Map<String, Object> advisorReport() {
        Map<String, Object> report = new LinkedHashMap<>();
        QlyroAdvisor current = advisor;
        report.put("enabled", current != null);
        if (current == null) {
            return report;
        }
        report.put("minSamples", current.advisor().minSamples());
        report.put("headroom", current.advisor().headroom());
        report.put("defaultListSize", current.defaultListSize());
        report.put("operations", current.recorder().operations());
        report.put(
                "suggestions",
                current.suggestions().stream().map(QlyroEndpoint::suggestion).toList());
        return report;
    }

    /**
     * The suggested {@code @listSize} lines.
     *
     * @return SDL text ending with a newline
     */
    public String sdl() {
        QlyroAdvisor current = advisor;
        return current == null
                ? "# QLYRO advisor is disabled; set qlyro.advisor.enabled=true to record observed list sizes.\n"
                : current.sdl();
    }

    private Map<String, Object> configSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("mode", config.mode().name().toLowerCase(java.util.Locale.ROOT));
        summary.put("costModel", config.costModel().name().toLowerCase(java.util.Locale.ROOT));
        summary.put("maxOperationCost", config.maxOperationCost());
        summary.put("defaultListSize", config.defaultListSize());
        summary.put(
                "baseCost",
                ordered(
                        "query", config.baseCostQuery(),
                        "mutation", config.baseCostMutation(),
                        "subscription", config.baseCostSubscription()));
        summary.put(
                "analysis",
                ordered(
                        "maxFields", config.maxFields(),
                        "maxDepth", config.maxDepth(),
                        "maxListSize", config.maxListSize()));
        summary.put("weightOverrides", config.weights().asMap().size());
        summary.put("skipIntrospection", config.skipIntrospection());
        summary.put("responseExtensions", config.responseExtensions());
        QlyroProperties.Budget budget = properties.getBudget();
        Map<String, Object> budgetSummary = new LinkedHashMap<>();
        budgetSummary.put("enabled", budget.isEnabled());
        if (budget.isEnabled()) {
            budgetSummary.put("store", budget.getStore().name().toLowerCase(java.util.Locale.ROOT));
            budgetSummary.put("capacity", budget.getCapacity());
            budgetSummary.put("restoreRate", budget.getRestoreRate());
            budgetSummary.put("clientKey", budget.getClientKey());
        }
        summary.put("budget", budgetSummary);
        QlyroProperties.Advisor advisorSettings = properties.getAdvisor();
        Map<String, Object> advisorSummary = new LinkedHashMap<>();
        advisorSummary.put("enabled", advisorSettings.isEnabled());
        advisorSummary.put("minSamples", advisorSettings.getMinSamples());
        advisorSummary.put("headroom", advisorSettings.getHeadroom());
        advisorSummary.put(
                "logInterval",
                advisorSettings.getLogInterval() == null
                        ? "off"
                        : advisorSettings.getLogInterval().toString());
        summary.put("advisor", advisorSummary);
        return summary;
    }

    private static List<Map<String, Object>> costDeltas(ListSizeRecorder recorder) {
        List<Map.Entry<String, ListSizeRecorder.CostDelta>> entries =
                new ArrayList<>(recorder.costs().entrySet());
        entries.sort(Comparator.comparingDouble((Map.Entry<String, ListSizeRecorder.CostDelta> e) ->
                        -Math.abs(e.getValue().delta()))
                .thenComparing(Map.Entry::getKey));
        List<Map<String, Object>> top = new ArrayList<>();
        for (Map.Entry<String, ListSizeRecorder.CostDelta> entry :
                entries.subList(0, Math.min(TOP_COORDINATES, entries.size()))) {
            ListSizeRecorder.CostDelta delta = entry.getValue();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("coordinate", entry.getKey());
            row.put("operations", delta.operations());
            row.put("estimated", round(delta.estimated()));
            row.put("actual", round(delta.actual()));
            row.put("delta", round(delta.delta()));
            top.add(row);
        }
        return top;
    }

    private static Map<String, Object> finding(LintFinding finding) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("severity", finding.severity().name());
        row.put("code", finding.code());
        if (finding.coordinate() != null) {
            row.put("coordinate", finding.coordinate());
        }
        row.put("message", finding.message());
        return row;
    }

    private static Map<String, Object> suggestion(Suggestion suggestion) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("coordinate", suggestion.coordinate());
        row.put("source", suggestion.source().name());
        row.put("samples", suggestion.samples());
        if (suggestion.samples() > 0) {
            row.put("p50", suggestion.p50());
            row.put("p95", suggestion.p95());
            row.put("p99", suggestion.p99());
            row.put("max", suggestion.max());
        }
        if (suggestion.source() != Suggestion.Source.SLICING_ARGUMENTS) {
            row.put("currentSize", suggestion.currentSize());
        }
        if (suggestion.suggestedSize() != null) {
            row.put("suggestedSize", suggestion.suggestedSize());
        }
        row.put("flags", suggestion.flags().stream().map(Enum::name).sorted().toList());
        Suggestion.Slicing slicing = suggestion.slicing();
        if (slicing != null) {
            row.put(
                    "slicing",
                    ordered(
                            "samples", slicing.samples(),
                            "requested", slicing.requested(),
                            "returned", slicing.returned(),
                            "returnedRatio", round(slicing.returnedRatio())));
        }
        return row;
    }

    private static Map<String, Object> ordered(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], Objects.requireNonNull(keysAndValues[i + 1]));
        }
        return map;
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
