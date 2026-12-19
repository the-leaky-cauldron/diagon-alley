package org.theleakycauldron.diagonalley.cartservice.controllers.controlleradvices;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;

import org.springframework.core.annotation.Order;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;

import org.theleakycauldron.diagonalley.cartservice.exceptions.CartAlreadyEmptyException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.CartChangedException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.EmptyCartCheckoutException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.InvalidItemQuantityException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.NoCartFoundException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.NoItemFoundInCartException;

@ControllerAdvice
@Order(10)
public class CartServiceControllerAdvices {

	@ExceptionHandler(CartAlreadyEmptyException.class)
	public ResponseEntity<ErrorResponse> cartAlreadyEmpty(CartAlreadyEmptyException ex) {
		return ResponseEntity.status(405)
				.body(ErrorResponse
						.create(ex, HttpStatusCode.valueOf(405), ex.getMessage()));
	}

	@ExceptionHandler(InvalidItemQuantityException.class)
	public ResponseEntity<ErrorResponse> invalidItemQuantity(InvalidItemQuantityException ex) {
		return ResponseEntity.status(400)
				.body(ErrorResponse
						.create(ex, HttpStatusCode.valueOf(400), ex.getMessage()));
	}

	@ExceptionHandler(EmptyCartCheckoutException.class)
	public ResponseEntity<ErrorResponse> emptyCartCheckout(EmptyCartCheckoutException ex) {
		return ResponseEntity.status(409)
				.body(ErrorResponse
						.create(ex, HttpStatusCode.valueOf(409), ex.getMessage()));
	}

	@ExceptionHandler(CartChangedException.class)
	public ResponseEntity<ErrorResponse> cartChanged(CartChangedException ex) {
		return ResponseEntity.status(409)
				.body(ErrorResponse
						.create(ex, HttpStatusCode.valueOf(409), ex.getMessage()));
	}

	@ExceptionHandler(NoCartFoundException.class)
	public ResponseEntity<ErrorResponse> noCartFound(NoCartFoundException ex) {
		return ResponseEntity.status(404)
				.body(ErrorResponse
						.create(ex, HttpStatusCode.valueOf(404), ex.getMessage()));
	}

	@ExceptionHandler(NoItemFoundInCartException.class)
	public ResponseEntity<ErrorResponse> noItemFoundInCart(NoItemFoundInCartException ex) {
		return ResponseEntity.status(404)
				.body(ErrorResponse
						.create(ex, HttpStatusCode.valueOf(404), ex.getMessage()));
	}
}
