package io.github.tejes49.qlyro.spring.budget;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import graphql.ExecutionInput;
import graphql.ExecutionResult;
import io.github.tejes49.qlyro.core.budget.CostBudget;
import io.github.tejes49.qlyro.core.engine.QlyroContextKeys;
import io.github.tejes49.qlyro.spring.QlyroAutoConfiguration;
import io.github.tejes49.qlyro.spring.TestBookstore;
import io.lettuce.core.RedisClient;
import java.io.IOException;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.graphql.autoconfigure.GraphQlAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.graphql.execution.GraphQlSource;
import org.springframework.graphql.execution.RuntimeWiringConfigurer;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;

/**
 * A Redis outage while the application runs (D-49e): the Redis container is stopped mid-test, requests
 * stay fast and are served uncharged (fail open, circuit breaker open), then it is started again and
 * charging resumes. The container is bound to a fixed host port so it keeps its address across the
 * restart. Needs Docker ({@code ./mvnw -Pit verify}).
 */
class RedisOutageIT {

    private static final int HOST_PORT = freePort();

    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine")
            .withExposedPorts(6379)
            .withCreateContainerCmdModifier(cmd -> Objects.requireNonNull(cmd.getHostConfig())
                    .withPortBindings(new PortBinding(Ports.Binding.bindPort(HOST_PORT), new ExposedPort(6379))));

    @BeforeAll
    static void startRedis() {
        REDIS.start();
    }

    @AfterAll
    static void stopRedis() {
        REDIS.stop();
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    QlyroAutoConfiguration.class, QlyroBudgetAutoConfiguration.class, GraphQlAutoConfiguration.class))
            .withBean(RuntimeWiringConfigurer.class, () -> TestBookstore.wiring(new AtomicInteger()))
            .withBean(
                    "redisClient",
                    RedisClient.class,
                    () -> RedisClient.create("redis://localhost:" + HOST_PORT),
                    definition -> definition.setDestroyMethodName("shutdown"))
            .withPropertyValues(
                    "qlyro.mode=enforce",
                    "qlyro.budget.enabled=true",
                    "qlyro.budget.store=redis",
                    "qlyro.budget.capacity=1000",
                    "qlyro.budget.restore-rate=1",
                    "qlyro.budget.redis.timeout=2s",
                    "qlyro.budget.redis.retry-after-failure=5s",
                    "qlyro.budget.redis.on-failure=open");

    private static ExecutionResult home(GraphQlSource source) {
        return source.graphQl()
                .execute(ExecutionInput.newExecutionInput(TestBookstore.HOME)
                        .graphQLContext(Map.of(QlyroContextKeys.CLIENT_KEY, "outage-client"))
                        .build());
    }

    @SuppressWarnings("unchecked")
    private static boolean charged(ExecutionResult result) {
        Map<String, Object> cost = (Map<String, Object>) result.getExtensions().get("cost");
        return cost.containsKey("budget");
    }

    @Test
    void requestsStayFastAndServedDuringAnOutageAndChargingResumesAfterIt() throws Exception {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            GraphQlSource source = context.getBean(GraphQlSource.class);
            Bucket4jRedisBudget budget = (Bucket4jRedisBudget) context.getBean(CostBudget.class);
            DockerClient docker = DockerClientFactory.instance().client();

            ExecutionResult before = home(source);
            assertThat(before.getErrors()).isEmpty();
            assertThat(charged(before)).isTrue();
            assertThat(budget.snapshot("outage-client").orElseThrow().remaining())
                    .isBetween(958L, 960L);

            docker.stopContainerCmd(REDIS.getContainerId()).withTimeout(5).exec();

            // the first request after the outage may wait for one bounded timeout, then opens the breaker
            long start = System.nanoTime();
            ExecutionResult first = home(source);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
            assertThat(first.getErrors()).isEmpty();
            assertThat(budget.isAvailable()).isFalse();

            start = System.nanoTime();
            for (int i = 0; i < 20; i++) {
                ExecutionResult during = home(source);
                assertThat(during.getErrors()).isEmpty();
                assertThat(during.<Object>getData()).isNotNull();
                assertThat(charged(during)).isFalse();
            }
            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("20 requests without touching Redis")
                    .isLessThan(Duration.ofSeconds(2));

            docker.startContainerCmd(REDIS.getContainerId()).exec();

            // after the 5 s window a probe finds Redis again (Lettuce reconnects with back-off)
            long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
            boolean resumed = false;
            while (!resumed && System.nanoTime() < deadline) {
                Thread.sleep(500);
                ExecutionResult after = home(source);
                assertThat(after.getErrors()).isEmpty();
                resumed = charged(after);
            }
            assertThat(resumed).as("charging resumed within 90 s").isTrue();
            assertThat(budget.isAvailable()).isTrue();

            long remaining = budget.snapshot("outage-client").orElseThrow().remaining();
            home(source);
            assertThat(budget.snapshot("outage-client").orElseThrow().remaining())
                    .as("charged again: net 42 per Home, 1 point/s refill")
                    .isLessThan(remaining);
        });
    }
}
