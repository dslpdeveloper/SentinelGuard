package com.sentinelguard.velocity;

import com.sentinelguard.contracts.common.v1.Transaction;
import com.sentinelguard.contracts.velocity.v1.RecordAndCountRequest;
import com.sentinelguard.contracts.velocity.v1.RecordAndCountResponse;
import com.sentinelguard.contracts.velocity.v1.VelocityServiceGrpc;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

public final class VelocityGrpcService extends VelocityServiceGrpc.VelocityServiceImplBase {

    private static final System.Logger LOG =
            System.getLogger(VelocityGrpcService.class.getName());

    private final RedisVelocityStore store;

    public VelocityGrpcService(RedisVelocityStore store) {
        this.store = store;
    }

    @Override
    public void recordAndCount(
            RecordAndCountRequest request, StreamObserver<RecordAndCountResponse> observer) {
        Transaction transaction = request.getTransaction();
        if (transaction.getTransactionId().isBlank()) {
            observer.onError(invalid("transaction_id is required"));
            return;
        }
        if (transaction.getCardToken().isBlank()
                && transaction.getIpAddress().isBlank()
                && transaction.getUserId().isBlank()) {
            observer.onError(invalid("card_token, ip_address or user_id is required"));
            return;
        }

        store.recordAndCount(transaction).whenComplete((counters, error) -> {
            if (error != null) {
                LOG.log(System.Logger.Level.WARNING, "Velocity store call failed", error);
                observer.onError(Status.UNAVAILABLE
                        .withDescription("velocity store is unavailable")
                        .asRuntimeException());
                return;
            }
            observer.onNext(RecordAndCountResponse.newBuilder()
                    .addAllCounters(counters)
                    .build());
            observer.onCompleted();
        });
    }

    private static RuntimeException invalid(String description) {
        return Status.INVALID_ARGUMENT.withDescription(description).asRuntimeException();
    }
}