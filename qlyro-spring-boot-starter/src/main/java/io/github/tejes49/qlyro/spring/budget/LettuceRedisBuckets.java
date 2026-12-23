package io.github.tejes49.qlyro.spring.budget;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.distributed.ExpirationAfterWriteStrategy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.redis.lettuce.Bucket4jLettuce;
import io.github.tejes49.qlyro.core.budget.BudgetDecision;
import io.github.tejes49.qlyro.core.budget.BudgetPolicy;
import io.lettuce.core.AbstractRedisClient;
import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.codec.ByteArrayCodec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;

/**
 * Bucket4j's compare-and-swap Lettuce proxy manager on a connection of its own, with every wait bounded
 * by {@code timeout} (D-49e): opening the connection (done on a background thread, so a slow connect
 * never blocks a request longer than {@code timeout}; a pending attempt is reused by the next call) and
 * each bucket operation (Bucket4j {@code requestTimeout}). {@link #connectInBackground()} starts the
 * first attempt at startup, so the slow first connect (Netty start-up) is usually done before traffic.
 */
final class LettuceRedisBuckets implements RedisBuckets {

    private final Supplier<AbstractRedisClient> client;
    private final String keyPrefix;
    private final Duration timeout;
    private final Object lock = new Object();
    private final ExecutorService connector = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "qlyro-redis-connect");
        thread.setDaemon(true);
        return thread;
    });

    private volatile @Nullable ProxyManager<String> proxies;
    private @Nullable Future<ProxyManager<String>> connecting;
    private @Nullable StatefulConnection<byte[], byte[]> connection;
    private boolean closed;

    LettuceRedisBuckets(Supplier<AbstractRedisClient> client, String keyPrefix, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    @Override
    public BudgetDecision consume(String clientKey, BudgetPolicy policy, long points) {
        return Buckets.consume(bucket(clientKey, policy), points);
    }

    @Override
    public void refund(String clientKey, BudgetPolicy policy, long points) {
        Buckets.refund(bucket(clientKey, policy), points);
    }

    @Override
    public long available(String clientKey, BudgetPolicy policy) {
        return bucket(clientKey, policy).getAvailableTokens();
    }

    @Override
    public void connectInBackground() {
        synchronized (lock) {
            if (!closed && proxies == null && connecting == null) {
                connecting = connector.submit(this::connect);
            }
        }
    }

    @Override
    public void close() {
        connector.shutdownNow();
        StatefulConnection<byte[], byte[]> open;
        synchronized (lock) {
            closed = true;
            open = connection;
            connection = null;
            proxies = null;
            connecting = null;
        }
        if (open != null) {
            open.close();
        }
    }

    private Bucket bucket(String clientKey, BudgetPolicy policy) {
        return proxies().getProxy(clientKey, () -> Buckets.configuration(policy));
    }

    private ProxyManager<String> proxies() {
        ProxyManager<String> current = proxies;
        if (current != null) {
            return current;
        }
        Future<ProxyManager<String>> attempt;
        synchronized (lock) {
            if (closed) {
                throw new IllegalStateException("QLYRO Redis budget is closed");
            }
            if (proxies != null) {
                return proxies;
            }
            if (connecting == null) {
                connecting = connector.submit(this::connect);
            }
            attempt = connecting;
        }
        try {
            ProxyManager<String> connected = attempt.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
            synchronized (lock) {
                proxies = connected;
                connecting = null;
            }
            return connected;
        } catch (TimeoutException e) {
            // keep the attempt: the next call waits for it again instead of starting another
            throw new IllegalStateException("Redis connection not established within " + timeout, e);
        } catch (ExecutionException e) {
            synchronized (lock) {
                if (connecting == attempt) {
                    connecting = null;
                }
            }
            throw new IllegalStateException("Redis connection failed: " + e.getCause(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while connecting to Redis", e);
        }
    }

    private ProxyManager<String> connect() {
        AbstractRedisClient redis = Objects.requireNonNull(client.get(), "Redis client");
        StatefulConnection<byte[], byte[]> open;
        Bucket4jLettuce.LettuceBasedProxyManagerBuilder<byte[]> builder;
        if (redis instanceof RedisClusterClient cluster) {
            StatefulRedisClusterConnection<byte[], byte[]> clusterConnection = cluster.connect(ByteArrayCodec.INSTANCE);
            open = clusterConnection;
            builder = Bucket4jLettuce.casBasedBuilder(clusterConnection);
        } else if (redis instanceof RedisClient standalone) {
            StatefulRedisConnection<byte[], byte[]> standaloneConnection = standalone.connect(ByteArrayCodec.INSTANCE);
            open = standaloneConnection;
            builder = Bucket4jLettuce.casBasedBuilder(standaloneConnection);
        } else {
            throw new IllegalStateException("Unsupported Lettuce client "
                    + redis.getClass().getName() + "; use a RedisClient or RedisClusterClient");
        }
        synchronized (lock) {
            if (closed) {
                open.close();
                throw new IllegalStateException("QLYRO Redis budget is closed");
            }
            connection = open;
        }
        ProxyManager<byte[]> bytes = builder.expirationAfterWrite(
                        ExpirationAfterWriteStrategy.basedOnTimeForRefillingBucketUpToMax(Duration.ZERO))
                .requestTimeout(timeout)
                .build();
        return bytes.withMapper((String key) -> (keyPrefix + key).getBytes(StandardCharsets.UTF_8));
    }
}
