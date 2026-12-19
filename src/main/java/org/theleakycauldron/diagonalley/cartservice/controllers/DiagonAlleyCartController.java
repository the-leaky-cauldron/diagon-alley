package org.theleakycauldron.diagonalley.cartservice.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.theleakycauldron.diagonalley.cartservice.dtos.*;
import org.theleakycauldron.diagonalley.cartservice.services.DiagonAlleyCartService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/cart-service")
@Tag(name = "Diagon alley Cart API", description = "API for managing cart")
public class DiagonAlleyCartController {

    private final DiagonAlleyCartService cartService;

    public DiagonAlleyCartController(
        DiagonAlleyCartService cartService
    ) {
        this.cartService = cartService;
    }

    @Operation(summary = "Adds item to cart", description = "Adds the product to the cart of the caller, creating the cart if needed. Returns details of item added")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "item added to cart"),
            @ApiResponse(responseCode = "400", description = "quantity is below 1 or the request body is invalid"),
            @ApiResponse(responseCode = "404", description = "product does not exist or was deleted"),
            @ApiResponse(responseCode = "409", description = "the quantity in the cart would be more than the available stock, the cart is unchanged; or the cart kept changing under this request"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @PostMapping("/item")
    public ResponseEntity<DiagonAlleyAddItemToCartResponseDTO> addItemToCart(@RequestBody @Valid DiagonAlleyAddItemToCartRequestDTO request) {

        DiagonAlleyAddItemToCartResponseDTO createCartResponseDTO = cartService.addItemToCart(currentUserId(), request);

        return ResponseEntity.ok(createCartResponseDTO);

    }

    @Operation(summary = "Removes item from cart", description = "Returns details of item removed")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "item removed from cart"),
            @ApiResponse(responseCode = "404", description = "caller has no cart"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @DeleteMapping("/item")
    public ResponseEntity<DiagonAlleyRemoveItemFromCartResponseDTO> removeItemFromCart(@RequestBody @Valid DiagonAlleyRemoveItemFromCartRequestDTO request) {

        DiagonAlleyRemoveItemFromCartResponseDTO deleteCartResponseDTO = cartService.removeItemFromCart(currentUserId(), request.getProductId());

        return ResponseEntity.ok(deleteCartResponseDTO);

    }

    @Operation(summary = "Updates an item in cart", description = "Sets the quantity of an item in the cart; a quantity of 0 removes the item. Returns the updated cart")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "item quantity updated"),
            @ApiResponse(responseCode = "400", description = "quantity is negative"),
            @ApiResponse(responseCode = "404", description = "caller has no cart, or the item is not in it"),
            @ApiResponse(responseCode = "409", description = "the quantity is more than the available stock, the cart is unchanged"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @PutMapping("/item")
    public ResponseEntity<DiagonAlleyUpdateCartResponseDTO> updateItemQuantity(@RequestParam String productId, @RequestParam int quantity) {

        DiagonAlleyUpdateCartResponseDTO updateCartResponseDTO = cartService.updateItemQuantity(currentUserId(), productId, quantity);

        return ResponseEntity.ok(updateCartResponseDTO);

    }

    @Operation(summary = "Gets the cart", description = "Returns cart details. A caller without a cart gets a new, empty one")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "cart of user"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @GetMapping
    public ResponseEntity<DiagonAlleyGetCartResponseDTO> getCart() {

        DiagonAlleyGetCartResponseDTO getCartResponseDTO = cartService.getCart(currentUserId());

        return ResponseEntity.ok(getCartResponseDTO);

    }

    @Operation(summary = "Clears the cart", description = "Deletes the cart of the caller. Returns details of cart")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "cart cleared"),
            @ApiResponse(responseCode = "405", description = "cart is already empty (caller has no cart)"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @DeleteMapping("/clear")
    public ResponseEntity<DiagonAlleyDeleteCartResponseDTO> clearCart() {

        DiagonAlleyDeleteCartResponseDTO deleteCartResponseDTO = cartService.clearCart(currentUserId());

        return ResponseEntity.ok(deleteCartResponseDTO);

    }

    @Operation(summary = "Checkouts the cart", description = "Checks that every product exists and is in stock, creates a Stripe payment session, then in one transaction takes the stock of every item, saves the order and deletes the cart. All items are taken or none. Returns the payment link")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "payment link created"),
            @ApiResponse(responseCode = "404", description = "caller has no cart"),
            @ApiResponse(responseCode = "409", description = "cart is empty; a product is deleted or short of stock (the message names it); or the cart changed during checkout. Nothing is taken and the cart is kept"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "Stripe session could not be created, or the order could not be saved (the session is closed); the cart is kept")
    })
    @PostMapping("/checkout")
    public ResponseEntity<DiagonAlleyPaymentResponseDTO> checkout() {

        DiagonAlleyPaymentResponseDTO response = cartService.checkout(currentUserId());

        return ResponseEntity.ok(response);

    }

    // The cart owner is always the caller. It is never read from the request.
    private String currentUserId() {
        return SecurityContextHolder.getContext().getAuthentication().getName();
    }
}
