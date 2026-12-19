package org.theleakycauldron.diagonalley.inventoryservice.services;

import java.util.UUID;

import org.theleakycauldron.diagonalley.inventoryservice.dtos.DiagonAlleyAdjustStockRequestDTO;
import org.theleakycauldron.diagonalley.inventoryservice.dtos.DiagonAlleyStockResponseDTO;

public interface DiagonAlleyStockService {

    /** The stock of an existing product. Throws ProductNotFoundException for an unknown or deleted one. */
    DiagonAlleyStockResponseDTO getStock(UUID productId);

    /** The quantity in the database right now; a product without a stock row has 0. */
    long getAvailableQuantity(String productId);

    /** Adds {@code request.change} (negative removes). Throws InsufficientStockException below 0. */
    DiagonAlleyStockResponseDTO adjustStock(UUID productId, DiagonAlleyAdjustStockRequestDTO request);

    /** Creates the stock row of a new product. Must run inside the transaction that saves the product. */
    void createStock(UUID productId, long quantity);

    /** Takes {@code quantity} in the caller's transaction. Returns false, and changes nothing, when it is not all available. */
    boolean takeStock(UUID productId, int quantity);

    /** Gives {@code quantity} back in the caller's transaction. */
    void returnStock(UUID productId, int quantity);
}
