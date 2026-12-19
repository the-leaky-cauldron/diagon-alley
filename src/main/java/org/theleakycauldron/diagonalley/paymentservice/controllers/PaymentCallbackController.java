package org.theleakycauldron.diagonalley.paymentservice.controllers;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.theleakycauldron.diagonalley.orderservice.services.DiagonAlleyOrderService;
import org.theleakycauldron.diagonalley.paymentservice.dtos.PaymentFailureResponseDTO;
import org.theleakycauldron.diagonalley.paymentservice.dtos.PaymentSuccessResponseDTO;

@RestController
@RequestMapping("/payment")
@Tag(name = "Diagon alley Payment API", description = "Public callbacks that Stripe redirects the buyer to after payment")
public class PaymentCallbackController {

    private final DiagonAlleyOrderService orderService;

    public PaymentCallbackController(
            DiagonAlleyOrderService orderService
    ) {
        this.orderService = orderService;
    }

    @Operation(summary = "Payment succeeded", description = "Asks Stripe whether the order was paid and, if so, marks it as completed. An order that is already paid answers 200 again without a change. Returns a confirmation message")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "payment confirmed"),
            @ApiResponse(responseCode = "400", description = "order id is not a valid uuid, or the order was deleted"),
            @ApiResponse(responseCode = "404", description = "order does not exist"),
            @ApiResponse(responseCode = "409", description = "Stripe does not report the order as paid, or the order was cancelled (Stripe is not asked then)"),
            @ApiResponse(responseCode = "500", description = "any server error"),
            @ApiResponse(responseCode = "502", description = "payment status could not be read from Stripe")
    })
    @GetMapping("/success")
    public ResponseEntity<PaymentSuccessResponseDTO> paymentSuccess(@RequestParam("orderId") UUID orderId,
            @RequestParam(value = "amount", required = false) String ignoredAmount) {

        // The amount in the URL can be edited by anyone, so it is ignored. The order's own amount is used.
        String amount = BigDecimal.valueOf(orderService.confirmPayment(orderId.toString()))
                .setScale(2, RoundingMode.HALF_UP).toPlainString();

        String message = "🎉 Payment Successful! Your order #" + orderId + " has been confirmed. Amount Paid: ₹" + amount +".";

        PaymentSuccessResponseDTO  response = PaymentSuccessResponseDTO.builder()
                .message(message)
                .build();
        return ResponseEntity.ok(response);

    }

    @Operation(summary = "Payment failed", description = "Ends an unpaid order: closes the Stripe session, sets the order to CANCELLED and gives its stock back, once. A cancelled order answers 200 again without a change. If Stripe says the order was paid, it is completed instead and the answer is 409")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "order cancelled, or it was cancelled already"),
            @ApiResponse(responseCode = "400", description = "order id is not a valid uuid, or the order was deleted"),
            @ApiResponse(responseCode = "404", description = "order does not exist"),
            @ApiResponse(responseCode = "409", description = "order is paid (or Stripe says it was), or Stripe has not closed the session yet; the order is settled later"),
            @ApiResponse(responseCode = "500", description = "any server error"),
            @ApiResponse(responseCode = "502", description = "Stripe could not be reached, nothing changed; the order is settled later")
    })
    @GetMapping("/failure")
    public ResponseEntity<PaymentFailureResponseDTO> paymentFailure(@RequestParam("orderId") UUID orderId) {

        String message = "❌ Payment for Order #" + orderId + " was unsuccessful. Please check your payment details and try again";

        orderService.markPaymentFailed(orderId.toString());

        PaymentFailureResponseDTO  response = PaymentFailureResponseDTO.builder()
                .message(message)
                .build();
        return ResponseEntity.ok(response);

    }

    
}
