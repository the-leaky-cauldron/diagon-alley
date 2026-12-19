package org.theleakycauldron.diagonalley.cartservice.exceptions;

public class EmptyCartCheckoutException extends RuntimeException {

    public EmptyCartCheckoutException(String message) {
        super(message);
    }
}
