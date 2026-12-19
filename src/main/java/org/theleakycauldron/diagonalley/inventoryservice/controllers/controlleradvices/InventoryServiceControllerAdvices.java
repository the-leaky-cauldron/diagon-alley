package org.theleakycauldron.diagonalley.inventoryservice.controllers.controlleradvices;

import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.theleakycauldron.diagonalley.inventoryservice.exceptions.InsufficientStockException;

@ControllerAdvice
@Order(60)
public class InventoryServiceControllerAdvices {

    @ExceptionHandler(InsufficientStockException.class)
    public ResponseEntity<ErrorResponse> insufficientStock(InsufficientStockException ex) {
        return ResponseEntity.status(409)
                .body(ErrorResponse
                        .create(ex, HttpStatusCode.valueOf(409), ex.getMessage()));
    }
}
