package org.theleakycauldron.diagonalley.paymentservice.exceptions;

public class PaymentStatusNotAvailableException extends RuntimeException{

    public PaymentStatusNotAvailableException(String message, Throwable e){
        super(message, e);
    }
}
