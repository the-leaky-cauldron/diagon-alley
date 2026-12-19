package org.theleakycauldron.diagonalley.productservice.controllers;

import java.net.URISyntaxException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyCreateCategoryRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyCreateProductRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyCreateProductResponseDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyDeleteProductRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyDeleteProductResponseDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyGetProductsResponseDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyUpdateProductRequestDTO;
import org.theleakycauldron.diagonalley.productservice.dtos.DiagonAlleyUpdateProductResponseDTO;
import org.theleakycauldron.diagonalley.productservice.services.DiagonAlleyProductService;

import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.theleakycauldron.diagonalley.dtos.DiagonAlleyResponseDTO;

import jakarta.validation.Valid;

/**
 * @author: Vijaysurya Mandala
 * @github: github/mandalavijaysurya (<a href="https://www.github.com/mandalavijaysurya"> Github</a>)
 */

@RestController
@RequestMapping("/product-service")
@Tag(name = "Diagon alley Product API", description = "API for managing products and categories")
public class DiagonAlleyProductController {

    private final DiagonAlleyProductService diagonAlleyService;

    public DiagonAlleyProductController(
        DiagonAlleyProductService diagonAlleyService
    ) {
        this.diagonAlleyService = diagonAlleyService;
    }

    @Operation(summary = "Adds a product", description = "Creates a product in an existing category. Returns details of the product created")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "201", description = "product created"),
            @ApiResponse(responseCode = "400", description = "request body is invalid"),
            @ApiResponse(responseCode = "404", description = "category does not exist"),
            @ApiResponse(responseCode = "409", description = "product already exists"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @PostMapping("/product")
    public ResponseEntity<DiagonAlleyCreateProductResponseDTO> addProduct(@RequestBody @Valid DiagonAlleyCreateProductRequestDTO requestDTO) throws URISyntaxException {
        DiagonAlleyCreateProductResponseDTO responseDTO = diagonAlleyService.addProduct(requestDTO);
        responseDTO.setStatusCode(201);
        return ResponseEntity.status(201).body(responseDTO);
    }

    @Operation(summary = "Adds a category", description = "Returns details of the category created")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "201", description = "category created"),
            @ApiResponse(responseCode = "400", description = "request body is invalid"),
            @ApiResponse(responseCode = "409", description = "category already exists"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @PostMapping("/category")
    public ResponseEntity<DiagonAlleyResponseDTO> addCategory(@RequestBody @Valid DiagonAlleyCreateCategoryRequestDTO requestDTO){
        DiagonAlleyResponseDTO responseDTO = diagonAlleyService.addCategory(requestDTO);
        responseDTO.setStatusCode(201);
        return ResponseEntity.status(201).body(responseDTO);

    }

    @Operation(summary = "Updates a product", description = "Finds the product by uuid, or by name when no uuid is given, and changes the fields that are sent")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "product updated"),
            @ApiResponse(responseCode = "400", description = "neither uuid nor name was sent, or the request body is invalid"),
            @ApiResponse(responseCode = "404", description = "product does not exist"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @PutMapping("/product")
    public ResponseEntity<DiagonAlleyResponseDTO> modifyProduct(@RequestBody @Valid DiagonAlleyUpdateProductRequestDTO requestDTO){
        DiagonAlleyUpdateProductResponseDTO responseDTO = diagonAlleyService.updateProduct(requestDTO);
        responseDTO.setStatusCode(200);
        return ResponseEntity.status(200).body(responseDTO);
    }

    /**
     * @deprecated updates a product, not a category. Use {@code PUT /product-service/product}.
     */
    @Operation(summary = "Updates a product (deprecated)", description = "Deprecated alias of PUT /product-service/product; it updates a product, not a category")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "product updated"),
            @ApiResponse(responseCode = "400", description = "neither uuid nor name was sent, or the request body is invalid"),
            @ApiResponse(responseCode = "404", description = "product does not exist"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @Deprecated
    @PutMapping("/category")
    public ResponseEntity<DiagonAlleyResponseDTO> modifyCategory(@RequestBody @Valid DiagonAlleyUpdateProductRequestDTO requestDTO){
        return modifyProduct(requestDTO);
    }

    @Operation(summary = "Searches products", description = "Returns the products whose tags match the query")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "matching products"),
            @ApiResponse(responseCode = "404", description = "no product has the given tags"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @GetMapping("/product")
    public ResponseEntity<DiagonAlleyGetProductsResponseDTO> getProductByName(@RequestParam String query){
        DiagonAlleyGetProductsResponseDTO responseDTO = diagonAlleyService.getProductByKeywords(query);
        return ResponseEntity.status(200).body(responseDTO);
    }

    @Operation(summary = "Deletes a product", description = "Marks the product as deleted and publishes the deletion")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "product deleted"),
            @ApiResponse(responseCode = "400", description = "request body is invalid"),
            @ApiResponse(responseCode = "404", description = "product does not exist"),
            @ApiResponse(responseCode = "409", description = "product is already deleted"),
            @ApiResponse(responseCode = "401", description = "token is invalid or expired"),
            @ApiResponse(responseCode = "403", description = "no token was sent"),
            @ApiResponse(responseCode = "500", description = "any server error")
    })
    @DeleteMapping("/product")
    public ResponseEntity<DiagonAlleyDeleteProductResponseDTO> deleteProduct(@RequestBody @Valid DiagonAlleyDeleteProductRequestDTO requestDTO){
        DiagonAlleyDeleteProductResponseDTO responseDTO = diagonAlleyService.deleteProduct(requestDTO);
        return ResponseEntity.status(200).body(responseDTO);
    }
}
