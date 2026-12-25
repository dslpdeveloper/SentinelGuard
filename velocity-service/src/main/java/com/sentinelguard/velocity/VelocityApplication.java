package com.sentinelguard.velocity;

import io.grpc.Server;
import io.grpc.ServerBuilder;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

public final class VelocityApplication {

    private static final System.Logger LOG =
            System.getLogger(VelocityApplication.class.getName());

    private VelocityApplication() {
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(env("VELOCITY_PORT", "9091"));
        String redisUrl = env("REDIS_URL", "redis://localhost:6379");
        Duration timeout = Duration.ofMillis(Long.parseLong(env("REDIS_TIMEOUT_MS", "50")));

        RedisVelocityStore store =
                new RedisVelocityStore(redisUrl, timeout, Clock.systemUTC());
        Server server = ServerBuilder.forPort(port)
                .addService(new VelocityGrpcService(store))
                .build()
                .start();
        LOG.log(System.Logger.Level.INFO, "Velocity service started on port " + port);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(server, store)));
        server.awaitTermination();
    }

    private static void stop(Server server, RedisVelocityStore store) {
        server.shutdown();
        try {
            if (!server.awaitTermination(5, TimeUnit.SECONDS)) {
                server.shutdownNow();
            }
        } catch (InterruptedException e) {
            server.shutdownNow();
            Thread.currentThread().interrupt();
        } finally {
            store.close();
        }
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}