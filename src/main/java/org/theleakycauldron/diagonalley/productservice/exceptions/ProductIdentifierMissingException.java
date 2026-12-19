package org.theleakycauldron.diagonalley.productservice.exceptions;

public class ProductIdentifierMissingException extends RuntimeException {

    public ProductIdentifierMissingException(String message) {
        super(message);
    }
}
