package io.github.tejes49.qlyro.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import graphql.language.OperationDefinition.Operation;
import io.github.tejes49.qlyro.core.schema.WeightOverrides;
import java.util.Map;
import org.junit.jupiter.api.Test;

class QlyroConfigTest {

    @Test
    void defaultsMatchTheConfigurationReference() {
        QlyroConfig config = QlyroConfig.defaults();

        assertThat(config.mode()).isEqualTo(Mode.MEASURE);
        assertThat(config.costModel()).isEqualTo(CostModelKind.FEDERATION);
        assertThat(config.maxOperationCost()).isEqualTo(1000);
        assertThat(config.defaultListSize()).isEqualTo(50);
        assertThat(config.baseCost(Operation.QUERY)).isZero();
        assertThat(config.baseCost(Operation.MUTATION)).isEqualTo(10);
        assertThat(config.baseCost(Operation.SUBSCRIPTION)).isZero();
        assertThat(config.weights()).isEqualTo(WeightOverrides.none());
        assertThat(config.maxFields()).isEqualTo(10_000);
        assertThat(config.maxDepth()).isEqualTo(30);
        assertThat(config.maxListSize()).isEqualTo(100_000);
        assertThat(config.skipIntrospection()).isTrue();
        assertThat(config.responseExtensions()).isTrue();
    }

    @Test
    void builderSetsEveryValueAndToBuilderRoundTrips() {
        QlyroConfig config = QlyroConfig.builder()
                .mode(Mode.ENFORCE)
                .costModel(CostModelKind.IBM)
                .maxOperationCost(500)
                .defaultListSize(10)
                .baseCostQuery(1)
                .baseCostMutation(2)
                .baseCostSubscription(3)
                .weights(WeightOverrides.of(Map.of("Query.a", 4.0)))
                .maxFields(100)
                .maxDepth(5)
                .maxListSize(1000)
                .skipIntrospection(false)
                .responseExtensions(false)
                .build();

        assertThat(config.toBuilder().build()).isEqualTo(config);
        assertThat(config.baseCost(Operation.SUBSCRIPTION)).isEqualTo(3);
        assertThat(config.mode()).isEqualTo(Mode.ENFORCE);
        assertThat(config.costModel()).isEqualTo(CostModelKind.IBM);
        assertThat(config.responseExtensions()).isFalse();
    }

    @Test
    void rejectsOutOfRangeValues() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> QlyroConfig.builder().maxOperationCost(-1).build());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> QlyroConfig.builder().defaultListSize(-1).build());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> QlyroConfig.builder().maxFields(0).build());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> QlyroConfig.builder().maxDepth(0).build());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> QlyroConfig.builder().maxListSize(-1).build());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> QlyroConfig.builder().baseCostMutation(-1).build())
                .withMessageContaining("baseCostMutation");
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> QlyroConfig.builder().baseCostQuery(Double.NaN).build());
    }
}
