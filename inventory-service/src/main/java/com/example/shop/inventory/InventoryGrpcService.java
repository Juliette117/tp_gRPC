package com.example.shop.inventory;

import com.example.shop.proto.common.v1.LineQuantity;
import com.example.shop.proto.inventory.v1.GetStockRequest;
import com.example.shop.proto.inventory.v1.InventoryServiceGrpc;
import com.example.shop.proto.inventory.v1.Reservation;
import com.example.shop.proto.inventory.v1.ReserveBatchRequest;
import com.example.shop.proto.inventory.v1.ReserveBatchResponse;
import com.example.shop.proto.inventory.v1.ReserveRequest;
import com.example.shop.proto.inventory.v1.RestockRequest;
import com.example.shop.proto.inventory.v1.RestockSummary;
import com.example.shop.proto.inventory.v1.StockLevel;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;

@GrpcService
public class InventoryGrpcService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private final InventoryStore inventory;

    public InventoryGrpcService(InventoryStore inventory) {
        this.inventory = inventory;
    }

    @Override
    public void getStock(GetStockRequest request, StreamObserver<StockLevel> responseObserver) {
        reply(responseObserver, () -> inventory.getStock(request.getSku()));
    }

    @Override
    public void reserve(ReserveRequest request, StreamObserver<Reservation> responseObserver) {
        reply(responseObserver, () -> inventory.reserve(List.of(LineQuantity.newBuilder()
                .setSku(request.getSku()).setQuantity(request.getQuantity()).build())).getReservations(0));
    }

    @Override
    public void reserveBatch(ReserveBatchRequest request, StreamObserver<ReserveBatchResponse> responseObserver) {
        reply(responseObserver, () -> inventory.reserve(request.getLinesList()));
    }

    @Override
    public StreamObserver<RestockRequest> restock(StreamObserver<RestockSummary> responseObserver) {
        return new StreamObserver<>() {
            private final LinkedHashMap<String, Integer> quantities = new LinkedHashMap<>();
            private long lineCount;
            private long totalUnits;
            private boolean finished;

            @Override
            public void onNext(RestockRequest request) {
                if (finished) {
                    return;
                }
                try {
                    InventoryStore.validateLine(request.getSku(), request.getQuantity());
                    InventoryStore.addQuantity(quantities, request.getSku(), request.getQuantity());
                    lineCount++;
                    totalUnits += request.getQuantity();
                } catch (StatusRuntimeException error) {
                    finished = true;
                    quantities.clear();
                    responseObserver.onError(error);
                }
            }

            @Override
            public void onError(Throwable error) {
                // Un flux abandonné n'applique aucun réapprovisionnement.
                finished = true;
                quantities.clear();
            }

            @Override
            public void onCompleted() {
                if (finished) {
                    return;
                }
                finished = true;
                // On applique le flux complet sous le verrou du stock, une seule fois.
                reply(responseObserver, () -> inventory.restock(quantities, lineCount, totalUnits));
            }
        };
    }

    private static <T> void reply(StreamObserver<T> observer, Supplier<T> operation) {
        try {
            observer.onNext(operation.get());
            observer.onCompleted();
        } catch (StatusRuntimeException error) {
            observer.onError(error);
        }
    }
}
