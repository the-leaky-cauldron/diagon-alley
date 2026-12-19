package org.theleakycauldron.diagonalley.inventoryservice.exceptions;

public class InsufficientStockException extends RuntimeException {

    public InsufficientStockException(String message) {
        super(message);
    }
}
