package com.sentinelguard.velocity;

import com.sentinelguard.contracts.common.v1.Dimension;
import com.sentinelguard.contracts.common.v1.Transaction;
import com.sentinelguard.contracts.common.v1.VelocityCounter;
import com.sentinelguard.contracts.common.v1.Window;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.TimeoutOptions;
import io.lettuce.core.api.StatefulRedisConnection;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public final class RedisVelocityStore implements AutoCloseable {

    private static final long MINUTE_MS = Duration.ofMinutes(1).toMillis();
    private static final long HOUR_MS = Duration.ofHours(1).toMillis();
    private static final long DAY_MS = Duration.ofDays(1).toMillis();

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> connection;
    private final Clock clock;
    private final String script;

    public RedisVelocityStore(String redisUrl, Duration commandTimeout, Clock clock) {
        this.clock = clock;
        this.script = loadScript();
        this.client = RedisClient.create(redisUrl);

        client.setOptions(ClientOptions.builder()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .timeoutOptions(TimeoutOptions.enabled(commandTimeout))
                .build());
        this.connection = client.connect();
    }

    public CompletableFuture<List<VelocityCounter>> recordAndCount(Transaction transaction) {
        long now = clock.millis();
        String id = transaction.getTransactionId();

        List<CompletableFuture<List<VelocityCounter>>> calls = new ArrayList<>();
        if (!transaction.getCardToken().isBlank()) {
            calls.add(count(Dimension.DIMENSION_CARD,
                    "velocity:card:" + transaction.getCardToken(), id, now));
        }
        if (!transaction.getIpAddress().isBlank()) {
            calls.add(count(Dimension.DIMENSION_IP,
                    "velocity:ip:" + transaction.getIpAddress(), id, now));
        }
        if (!transaction.getUserId().isBlank()) {
            calls.add(count(Dimension.DIMENSION_USER,
                    "velocity:user:" + transaction.getUserId(), id, now));
        }

        return CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> calls.stream()
                        .flatMap(call -> call.join().stream())
                        .toList());
    }

    private CompletableFuture<List<VelocityCounter>> count(
            Dimension dimension, String key, String transactionId, long now) {
        RedisFuture<List<Long>> result = connection.async().eval(
                script,
                ScriptOutputType.MULTI,
                new String[] {key},
                transactionId,
                Long.toString(now),
                Long.toString(now - MINUTE_MS),
                Long.toString(now - HOUR_MS),
                Long.toString(now - DAY_MS),
                Long.toString(DAY_MS));

        return result.toCompletableFuture().thenApply(counts -> List.of(
                counter(dimension, Window.WINDOW_MINUTE, counts.get(0)),
                counter(dimension, Window.WINDOW_HOUR, counts.get(1)),
                counter(dimension, Window.WINDOW_DAY, counts.get(2))));
    }

    private static VelocityCounter counter(Dimension dimension, Window window, long count) {
        return VelocityCounter.newBuilder()
                .setDimension(dimension)
                .setWindow(window)
                .setCount(count)
                .build();
    }

    private static String loadScript() {
        try (InputStream input =
                RedisVelocityStore.class.getResourceAsStream("/record_and_count.lua")) {
            if (input == null) {
                throw new IllegalStateException("record_and_count.lua not found");
            }
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void close() {
        connection.close();
        client.shutdown();
    }
}