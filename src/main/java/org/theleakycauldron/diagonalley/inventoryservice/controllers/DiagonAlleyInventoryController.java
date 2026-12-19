package org.theleakycauldron.diagonalley.inventoryservice.controllers;

import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.theleakycauldron.diagonalley.inventoryservice.dtos.DiagonAlleyAdjustStockRequestDTO;
import org.theleakycauldron.diagonalley.inventoryservice.dtos.DiagonAlleyStockResponseDTO;
import org.theleakycauldron.diagonalley.inventoryservice.services.DiagonAlleyStockService;

@RestController
@RequestMapping("/inventory-service")
@Tag(name = "Diagon alley Inventory API", description = "API for managing the stock of products")
public class DiagonAlleyInventoryController {

    private final DiagonAlleyStockService stockService;

    public DiagonAlleyInventoryController(
        DiagonAlleyStockService stockService
    ) {
        this.stockService = stockService;
    }

    @Operation(summary = "Gets the stock of a product", description = "Returns the available quantity. A product without a stock row has 0")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "available quantity"),
            @ApiResponse(responseCode = "400", description = "product id is not a valid uuid"),
            @ApiResponse(responseCode = "404", description = "product does not exist or was deleted"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @GetMapping("/stock/{productId}")
    public ResponseEntity<DiagonAlleyStockResponseDTO> getStock(@PathVariable UUID productId) {

        return ResponseEntity.ok(stockService.getStock(productId));

    }

    @Operation(summary = "Adjusts the stock of a product", description = "Adds the change to the available quantity, or removes it when negative. Returns the new quantity")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "stock adjusted"),
            @ApiResponse(responseCode = "400", description = "product id is not a valid uuid, or change is missing, 0 or beyond 1,000,000 either way"),
            @ApiResponse(responseCode = "404", description = "product does not exist or was deleted"),
            @ApiResponse(responseCode = "409", description = "the quantity would go below 0, nothing was changed"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @PostMapping("/stock/{productId}/adjust")
    public ResponseEntity<DiagonAlleyStockResponseDTO> adjustStock(@PathVariable UUID productId, @RequestBody @Valid DiagonAlleyAdjustStockRequestDTO request) {

        return ResponseEntity.ok(stockService.adjustStock(productId, request));

    }
}
