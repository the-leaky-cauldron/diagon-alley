package org.theleakycauldron.diagonalley.orderservice.exceptions;

public class PaymentNotCompletedException extends RuntimeException{

    public PaymentNotCompletedException(String message){
        super(message);
    }
}
