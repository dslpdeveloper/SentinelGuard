package com.sentinelguard.velocity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sentinelguard.contracts.common.v1.Dimension;
import com.sentinelguard.contracts.common.v1.Transaction;
import com.sentinelguard.contracts.common.v1.VelocityCounter;
import com.sentinelguard.contracts.common.v1.Window;
import com.sentinelguard.contracts.velocity.v1.RecordAndCountRequest;
import com.sentinelguard.contracts.velocity.v1.RecordAndCountResponse;
import com.sentinelguard.contracts.velocity.v1.VelocityServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

class VelocityServiceTest {

    private final MutableClock clock = new MutableClock();
    private GenericContainer<?> redis;
    private RedisVelocityStore store;
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws Exception {
        redis = new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine"))
                .withExposedPorts(6379);
        redis.start();
        String url = "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379);
        store = new RedisVelocityStore(url, Duration.ofSeconds(2), clock);

        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name)
                .addService(new VelocityGrpcService(store))
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(name).build();
    }

    @AfterEach
    void stop() {
        if (channel != null) {
            channel.shutdownNow();
        }
        if (server != null) {
            server.shutdownNow();
        }
        if (store != null) {
            store.close();
        }
        redis.stop();
    }

    @Test
    void countsEveryDimensionAndWindow() {
        Transaction.Builder transaction = Transaction.newBuilder()
                .setCardToken("card-1")
                .setIpAddress("203.0.113.10")
                .setUserId("user-1");

        send(transaction.setTransactionId("tx-1").build());
        RecordAndCountResponse response = send(transaction.setTransactionId("tx-2").build());

        assertThat(response.getCountersList())
                .hasSize(9)
                .allSatisfy(counter -> assertThat(counter.getCount()).isEqualTo(2));
    }

    @Test
    void retryDoesNotIncreaseCounters() {
        send(cardTransaction("tx-1"));
        RecordAndCountResponse retry = send(cardTransaction("tx-1"));

        assertThat(cardCount(retry, Window.WINDOW_DAY)).isEqualTo(1);
    }

    @Test
    void oldTransactionsLeaveWindows() {
        send(cardTransaction("tx-1"));

        clock.advance(Duration.ofMinutes(1));
        RecordAndCountResponse afterMinute = send(cardTransaction("tx-2"));
        assertThat(cardCount(afterMinute, Window.WINDOW_MINUTE)).isEqualTo(1);
        assertThat(cardCount(afterMinute, Window.WINDOW_HOUR)).isEqualTo(2);

        clock.advance(Duration.ofHours(1));
        RecordAndCountResponse afterHour = send(cardTransaction("tx-3"));
        assertThat(cardCount(afterHour, Window.WINDOW_HOUR)).isEqualTo(1);
        assertThat(cardCount(afterHour, Window.WINDOW_DAY)).isEqualTo(3);

        clock.advance(Duration.ofDays(1));
        RecordAndCountResponse afterDay = send(cardTransaction("tx-4"));
        assertThat(cardCount(afterDay, Window.WINDOW_DAY)).isEqualTo(1);
    }

    @Test
    void concurrentTransactionsAreNotLost() {
        IntStream.range(0, 100).parallel()
                .forEach(i -> send(cardTransaction(UUID.randomUUID().toString())));

        RecordAndCountResponse last = send(cardTransaction("tx-last"));
        assertThat(cardCount(last, Window.WINDOW_MINUTE)).isEqualTo(101);
    }

    @Test
    void rejectsTransactionWithoutId() {
        assertThat(failureCode(cardTransaction("")))
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void reportsUnavailableWhenRedisIsDown() {
        redis.stop();

        assertThat(failureCode(cardTransaction("tx-1")))
                .isEqualTo(Status.Code.UNAVAILABLE);
    }

    private RecordAndCountResponse send(Transaction transaction) {
        return VelocityServiceGrpc.newBlockingStub(channel)
                .withDeadlineAfter(10, TimeUnit.SECONDS)
                .recordAndCount(RecordAndCountRequest.newBuilder()
                        .setTransaction(transaction)
                        .build());
    }

    private Status.Code failureCode(Transaction transaction) {
        StatusRuntimeException error = catchThrowableOfType(
                StatusRuntimeException.class, () -> send(transaction));
        return error.getStatus().getCode();
    }

    private static Transaction cardTransaction(String id) {
        return Transaction.newBuilder()
                .setTransactionId(id)
                .setCardToken("card-1")
                .build();
    }

    private static long cardCount(RecordAndCountResponse response, Window window) {
        return response.getCountersList().stream()
                .filter(counter -> counter.getDimension() == Dimension.DIMENSION_CARD)
                .filter(counter -> counter.getWindow() == window)
                .mapToLong(VelocityCounter::getCount)
                .findFirst()
                .orElseThrow();
    }
}