package org.theleakycauldron.diagonalley.orderservice.exceptions;

public class InvalidOrderStatusChangeException extends RuntimeException{

    public InvalidOrderStatusChangeException(String message){
        super(message);
    }
}
