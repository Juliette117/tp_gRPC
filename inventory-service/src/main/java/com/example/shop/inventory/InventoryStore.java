package com.example.shop.inventory;

import com.example.shop.proto.common.v1.LineQuantity;
import com.example.shop.proto.inventory.v1.Reservation;
import com.example.shop.proto.inventory.v1.ReserveBatchResponse;
import com.example.shop.proto.inventory.v1.RestockSummary;
import com.example.shop.proto.inventory.v1.StockLevel;
import io.grpc.Status;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class InventoryStore {

    private final Map<String, Integer> stock = new HashMap<>(Map.of(
            "BOOK-001", 10, "BOOK-002", 3, "ELEC-001", 5, "ELEC-002", 0, "CLOT-001", 20));

    public synchronized StockLevel getStock(String sku) {
        return level(sku, stock.getOrDefault(sku, 0));
    }

    // Toutes les opérations qui lisent ou modifient le stock utilisent le même verrou.
    public synchronized ReserveBatchResponse reserve(List<LineQuantity> lines) {
        if (lines.isEmpty()) {
            throw Status.INVALID_ARGUMENT.withDescription("Une réservation doit contenir au moins une ligne.")
                    .asRuntimeException();
        }

        var quantities = new LinkedHashMap<String, Integer>();
        for (var line : lines) {
            validateLine(line.getSku(), line.getQuantity());
            addQuantity(quantities, line.getSku(), line.getQuantity());
        }

        var remaining = new LinkedHashMap<String, Integer>();
        for (var entry : quantities.entrySet()) {
            int available = stock.getOrDefault(entry.getKey(), 0);
            if (available < entry.getValue()) {
                throw Status.FAILED_PRECONDITION
                        .withDescription("Stock insuffisant pour " + entry.getKey() + " : disponible=" + available)
                        .asRuntimeException();
            }
            remaining.put(entry.getKey(), available - entry.getValue());
        }

        var response = ReserveBatchResponse.newBuilder();
        remaining.forEach((sku, quantity) -> response.addReservations(Reservation.newBuilder()
                .setReservationId(UUID.randomUUID().toString())
                .setSku(sku)
                .setReservedQuantity(quantities.get(sku))
                .setRemainingQuantity(quantity)));

        // Aucune modification avant d'avoir validé toutes les lignes et construit le résultat.
        var result = response.build();
        stock.putAll(remaining);
        return result;
    }

    public synchronized RestockSummary restock(Map<String, Integer> quantities, long lineCount, long totalUnits) {
        var updated = new LinkedHashMap<String, Integer>();
        for (var entry : quantities.entrySet()) {
            var sku = entry.getKey();
            validateLine(sku, entry.getValue());
            try {
                updated.put(sku, Math.addExact(stock.getOrDefault(sku, 0), entry.getValue()));
            } catch (ArithmeticException error) {
                throw Status.INVALID_ARGUMENT.withDescription("Quantité trop grande pour " + sku)
                        .asRuntimeException();
            }
        }

        var response = RestockSummary.newBuilder().setLineCount(lineCount).setTotalUnits(totalUnits);
        updated.forEach((sku, quantity) -> response.addFinalStockLevels(level(sku, quantity)));
        var result = response.build();
        stock.putAll(updated);
        return result;
    }

    static void validateLine(String sku, int quantity) {
        if (sku.isBlank() || quantity <= 0) {
            throw Status.INVALID_ARGUMENT.withDescription("Le SKU doit être renseigné et la quantité positive.")
                    .asRuntimeException();
        }
    }

    static void addQuantity(Map<String, Integer> quantities, String sku, int quantity) {
        try {
            quantities.merge(sku, quantity, Math::addExact);
        } catch (ArithmeticException error) {
            throw Status.INVALID_ARGUMENT.withDescription("Quantité cumulée trop grande pour " + sku)
                    .asRuntimeException();
        }
    }

    private static StockLevel level(String sku, int quantity) {
        return StockLevel.newBuilder().setSku(sku).setAvailableQuantity(quantity).build();
    }
}
