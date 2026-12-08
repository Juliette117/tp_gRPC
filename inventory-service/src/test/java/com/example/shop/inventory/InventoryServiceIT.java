package com.example.shop.inventory;

import com.example.shop.proto.common.v1.LineQuantity;
import com.example.shop.proto.inventory.v1.GetStockRequest;
import com.example.shop.proto.inventory.v1.InventoryServiceGrpc;
import com.example.shop.proto.inventory.v1.ReserveBatchRequest;
import com.example.shop.proto.inventory.v1.ReserveRequest;
import com.example.shop.proto.inventory.v1.RestockRequest;
import com.example.shop.proto.inventory.v1.RestockSummary;
import com.example.shop.proto.inventory.v1.StockLevel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.test.annotation.DirtiesContext;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@AutoConfigureTestGrpcTransport
@ImportGrpcClients(types = {
        InventoryServiceGrpc.InventoryServiceBlockingStub.class,
        InventoryServiceGrpc.InventoryServiceStub.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@Timeout(15)
class InventoryServiceIT {

    @Autowired
    private InventoryServiceGrpc.InventoryServiceBlockingStub inventory;

    @Autowired
    private InventoryServiceGrpc.InventoryServiceStub streamingInventory;

    @Test
    void exposesInitialStockAndReturnsZeroForAnUnknownSku() {
        Map.of("BOOK-001", 10, "BOOK-002", 3, "ELEC-001", 5, "ELEC-002", 0, "CLOT-001", 20)
                .forEach((sku, expected) -> assertThat(stock(sku)).isEqualTo(expected));
        assertThat(stock("UNKNOWN")).isZero();
    }

    @Test
    void reservesStockAndReturnsAnIdentifier() {
        var reservation = inventory.reserve(reserve("BOOK-001", 2));

        assertThat(reservation.getReservationId()).isNotBlank();
        assertThat(reservation.getSku()).isEqualTo("BOOK-001");
        assertThat(reservation.getReservedQuantity()).isEqualTo(2);
        assertThat(reservation.getRemainingQuantity()).isEqualTo(8);
        assertThat(stock("BOOK-001")).isEqualTo(8);
    }

    @Test
    void rejectsInvalidReservationsWithoutChangingStock() {
        for (var request : new ReserveRequest[]{reserve("", 1), reserve(" ", 1),
                reserve("BOOK-001", 0), reserve("BOOK-001", -1)}) {
            var error = assertThrows(StatusRuntimeException.class, () -> inventory.reserve(request));
            assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        }
        assertThat(stock("BOOK-001")).isEqualTo(10);
    }

    @Test
    void rejectsInsufficientAndUnknownStock() {
        for (var request : new ReserveRequest[]{reserve("BOOK-002", 4), reserve("UNKNOWN", 1)}) {
            var error = assertThrows(StatusRuntimeException.class, () -> inventory.reserve(request));
            assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
        }
        assertThat(stock("BOOK-002")).isEqualTo(3);
    }

    @Test
    void reservesAllLinesOfAGroup() {
        var result = inventory.reserveBatch(batch(line("BOOK-001", 2), line("ELEC-001", 1)));

        assertThat(result.getReservationsList()).hasSize(2)
                .allSatisfy(reservation -> assertThat(reservation.getReservationId()).isNotBlank());
        assertThat(stock("BOOK-001")).isEqualTo(8);
        assertThat(stock("ELEC-001")).isEqualTo(4);
    }

    @Test
    void neverPartiallyReservesAGroup() {
        inventory.reserve(reserve("BOOK-001", 2));

        var error = assertThrows(StatusRuntimeException.class,
                () -> inventory.reserveBatch(batch(line("BOOK-001", 1), line("BOOK-002", 5))));

        assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(stock("BOOK-001")).isEqualTo(8);
        assertThat(stock("BOOK-002")).isEqualTo(3);
    }

    @Test
    void groupsDuplicateSkusBeforeReserving() {
        var result = inventory.reserveBatch(batch(line("BOOK-001", 2), line("BOOK-001", 3)));

        assertThat(result.getReservationsList()).singleElement().satisfies(reservation -> {
            assertThat(reservation.getReservedQuantity()).isEqualTo(5);
            assertThat(reservation.getRemainingQuantity()).isEqualTo(5);
        });
        assertThat(stock("BOOK-001")).isEqualTo(5);
    }

    @Test
    void rejectsDuplicateLinesWhoseSumExceedsStock() {
        var error = assertThrows(StatusRuntimeException.class,
                () -> inventory.reserveBatch(batch(line("BOOK-002", 2), line("BOOK-002", 2))));

        assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(stock("BOOK-002")).isEqualTo(3);
    }

    @Test
    void validatesEveryLineBeforeChangingStock() {
        for (var request : new ReserveBatchRequest[]{batch(), batch(line("BOOK-001", 1), line("", 1)),
                batch(line("BOOK-001", 1), line("BOOK-002", 0)),
                batch(line("BOOK-001", Integer.MAX_VALUE), line("BOOK-001", 1))}) {
            var error = assertThrows(StatusRuntimeException.class, () -> inventory.reserveBatch(request));
            assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        }
        assertThat(stock("BOOK-001")).isEqualTo(10);
    }

    @Test
    void restocksSeveralLinesInOneStream() throws Exception {
        var response = new Response<RestockSummary>();
        var requests = streamingInventory.restock(response);
        requests.onNext(restock("ELEC-002", 5));
        requests.onNext(restock("ELEC-002", 3));
        requests.onNext(restock("NEW-001", 7));

        assertThat(response.result).isNotDone();
        assertThat(stock("ELEC-002")).isZero();
        requests.onCompleted();
        var summary = response.result.get(5, TimeUnit.SECONDS);

        assertThat(summary.getLineCount()).isEqualTo(3);
        assertThat(summary.getTotalUnits()).isEqualTo(15);
        assertThat(summary.getFinalStockLevelsList().stream()
                .collect(Collectors.toMap(StockLevel::getSku, StockLevel::getAvailableQuantity)))
                .containsExactlyInAnyOrderEntriesOf(Map.of("ELEC-002", 8, "NEW-001", 7));
        assertThat(stock("ELEC-002")).isEqualTo(8);
        assertThat(stock("NEW-001")).isEqualTo(7);
    }

    @Test
    void rejectsAnInvalidRestockStreamWithoutApplyingEarlierLines() throws Exception {
        var response = new Response<RestockSummary>();
        var requests = streamingInventory.restock(response);
        requests.onNext(restock("ELEC-002", 5));
        requests.onNext(restock("NEW-001", -1));
        requests.onCompleted();

        var error = assertThrows(ExecutionException.class, () -> response.result.get(5, TimeUnit.SECONDS));
        assertThat(Status.fromThrowable(error).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(stock("ELEC-002")).isZero();
        assertThat(stock("NEW-001")).isZero();
    }

    @Test
    void doesNotApplyAnAbandonedRestockStream() throws Exception {
        var response = new Response<RestockSummary>();
        var requests = streamingInventory.restock(response);
        requests.onNext(restock("ELEC-002", 5));
        requests.onError(Status.CANCELLED.asRuntimeException());

        assertThrows(ExecutionException.class, () -> response.result.get(5, TimeUnit.SECONDS));
        assertThat(stock("ELEC-002")).isZero();
    }

    @Test
    void rejectsAnOverflowWithoutApplyingAnyRestockLine() throws Exception {
        var response = new Response<RestockSummary>();
        var requests = streamingInventory.restock(response);
        requests.onNext(restock("ELEC-002", 5));
        requests.onNext(restock("BOOK-001", Integer.MAX_VALUE));
        requests.onCompleted();

        var error = assertThrows(ExecutionException.class, () -> response.result.get(5, TimeUnit.SECONDS));
        assertThat(Status.fromThrowable(error).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(stock("ELEC-002")).isZero();
        assertThat(stock("BOOK-001")).isEqualTo(10);
    }

    @Test
    void simultaneousSimpleAndGroupedReservationsNeverProduceNegativeStock() throws Exception {
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<Boolean>>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int index = 0; index < 20; index++) {
                boolean grouped = index % 2 == 0;
                results.add(executor.submit(() -> {
                    start.await();
                    try {
                        if (grouped) {
                            inventory.reserveBatch(batch(line("BOOK-002", 1)));
                        } else {
                            inventory.reserve(reserve("BOOK-002", 1));
                        }
                        return true;
                    } catch (StatusRuntimeException error) {
                        assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
                        return false;
                    }
                }));
            }
            start.countDown();
            int successes = 0;
            for (var result : results) {
                if (result.get(5, TimeUnit.SECONDS)) {
                    successes++;
                }
            }
            assertThat(successes).isEqualTo(3);
        }
        assertThat(stock("BOOK-002")).isZero();
    }

    private int stock(String sku) {
        return inventory.getStock(GetStockRequest.newBuilder().setSku(sku).build()).getAvailableQuantity();
    }

    private static ReserveRequest reserve(String sku, int quantity) {
        return ReserveRequest.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static LineQuantity line(String sku, int quantity) {
        return LineQuantity.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static ReserveBatchRequest batch(LineQuantity... lines) {
        return ReserveBatchRequest.newBuilder().addAllLines(java.util.List.of(lines)).build();
    }

    private static RestockRequest restock(String sku, int quantity) {
        return RestockRequest.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static class Response<T> implements StreamObserver<T> {
        private final CompletableFuture<T> result = new CompletableFuture<>();

        @Override
        public void onNext(T value) {
            result.complete(value);
        }

        @Override
        public void onError(Throwable error) {
            result.completeExceptionally(error);
        }

        @Override
        public void onCompleted() {
        }
    }
}
