package org.theleakycauldron.diagonalley.cartservice.exceptions;

public class InvalidItemQuantityException extends RuntimeException {

    public InvalidItemQuantityException(String message) {
        super(message);
    }
}
