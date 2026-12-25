package com.sentinelguard.contracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sentinelguard.contracts.common.v1.Money;
import com.sentinelguard.contracts.common.v1.Transaction;
import com.sentinelguard.contracts.decision.v1.DecisionServiceGrpc;
import com.sentinelguard.contracts.decision.v1.EvaluateRequest;
import com.sentinelguard.contracts.decision.v1.EvaluateResponse;
import com.sentinelguard.contracts.decision.v1.Verdict;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DecisionContractTest {

    private static final String HANGING_ID = "tx-hanging";

    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void startServer() throws Exception {
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name)
                .addService(new FakeDecisionService())
                .build()
                .start();
        channel = InProcessChannelBuilder.forName(name).build();
    }

    @AfterEach
    void stopServer() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void returnsVerdictOverGrpc() {
        EvaluateResponse response = DecisionServiceGrpc.newBlockingStub(channel)
                .withDeadlineAfter(5, TimeUnit.SECONDS)
                .evaluate(request("tx-1"));

        assertThat(response.getTransactionId()).isEqualTo("tx-1");
        assertThat(response.getVerdict()).isEqualTo(Verdict.VERDICT_CHALLENGE);
        assertThat(response.hasRiskScore()).isFalse();
    }

    @Test
    void failsWithDeadlineExceededWhenServiceHangs() {
        StatusRuntimeException error = catchThrowableOfType(
                StatusRuntimeException.class,
                () -> DecisionServiceGrpc.newBlockingStub(channel)
                        .withDeadlineAfter(100, TimeUnit.MILLISECONDS)
                        .evaluate(request(HANGING_ID)));

        assertThat(error.getStatus().getCode())
                .isEqualTo(Status.Code.DEADLINE_EXCEEDED);
    }

    @Test
    void missingVerdictIsNotAllow() {
        assertThat(EvaluateResponse.getDefaultInstance().getVerdict())
                .isEqualTo(Verdict.VERDICT_UNSPECIFIED);
    }

    private static EvaluateRequest request(String transactionId) {
        return EvaluateRequest.newBuilder()
                .setTransaction(Transaction.newBuilder()
                        .setTransactionId(transactionId)
                        .setCardToken("card-token-1")
                        .setAmount(Money.newBuilder()
                                .setCurrency("USD")
                                .setMinorUnits(1050)))
                .build();
    }

    private static final class FakeDecisionService
            extends DecisionServiceGrpc.DecisionServiceImplBase {

        @Override
        public void evaluate(
                EvaluateRequest request, StreamObserver<EvaluateResponse> observer) {
            String id = request.getTransaction().getTransactionId();
            if (HANGING_ID.equals(id)) {
                return; // Имитация зависшего сервиса
            }
            observer.onNext(EvaluateResponse.newBuilder()
                    .setTransactionId(id)
                    .setVerdict(Verdict.VERDICT_CHALLENGE)
                    .build());
            observer.onCompleted();
        }
    }
}