package io.github.tejes49.qlyro.spring.advisor;

import io.github.tejes49.qlyro.core.QlyroConfig;
import io.github.tejes49.qlyro.core.advisor.Advisor;
import io.github.tejes49.qlyro.core.advisor.ListSizeRecorder;
import io.github.tejes49.qlyro.core.advisor.Suggestion;
import io.github.tejes49.qlyro.core.schema.CostModel;
import io.github.tejes49.qlyro.core.schema.CostModelCache;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.graphql.execution.GraphQlSource;

/**
 * The advisor for the application's live schema: combines the {@link ListSizeRecorder} that the
 * instrumentation fills with the current {@code @listSize} values of the schema.
 */
public class QlyroAdvisor {

    private final ObjectProvider<GraphQlSource> graphQlSource;
    private final QlyroConfig config;
    private final ListSizeRecorder recorder;
    private final Advisor advisor;
    private final CostModelCache models;

    /**
     * Creates the advisor.
     *
     * @param graphQlSource the application's GraphQL source (its schema)
     * @param config configuration (weight overrides, default list size)
     * @param recorder the observations
     * @param advisor minimum samples and headroom
     */
    public QlyroAdvisor(
            ObjectProvider<GraphQlSource> graphQlSource,
            QlyroConfig config,
            ListSizeRecorder recorder,
            Advisor advisor) {
        this.graphQlSource = graphQlSource;
        this.config = config;
        this.recorder = recorder;
        this.advisor = advisor;
        this.models = new CostModelCache(config.weights());
    }

    /**
     * Returns the observations.
     *
     * @return the recorder
     */
    public ListSizeRecorder recorder() {
        return recorder;
    }

    /**
     * Returns the minimum samples and headroom in use.
     *
     * @return the core advisor
     */
    public Advisor advisor() {
        return advisor;
    }

    /**
     * Returns the default list size suggestions are compared with.
     *
     * @return {@code qlyro.default-list-size}
     */
    public int defaultListSize() {
        return config.defaultListSize();
    }

    /**
     * Returns the suggestions for the live schema.
     *
     * @return one per observed coordinate, sorted by coordinate; empty without a schema
     */
    public List<Suggestion> suggestions() {
        return model().map(model -> advisor.suggest(recorder, model, config.defaultListSize()))
                .orElse(List.of());
    }

    /**
     * Returns the suggested {@code @listSize} lines for the live schema.
     *
     * @return SDL text ending with a newline
     */
    public String sdl() {
        Optional<CostModel> model = model();
        return model.map(m -> advisor.sdl(advisor.suggest(recorder, m, config.defaultListSize()), m))
                .orElse("# QLYRO advisor: no GraphQL schema available.\n");
    }

    private Optional<CostModel> model() {
        GraphQlSource source = graphQlSource.getIfAvailable();
        return source == null ? Optional.empty() : Optional.of(models.get(source.schema()));
    }
}
