package org.theleakycauldron.diagonalley.inventoryservice.services.implementations;

import java.time.LocalDateTime;
import java.util.UUID;

import com.fasterxml.uuid.impl.TimeBasedReorderedGenerator;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.theleakycauldron.diagonalley.inventoryservice.dtos.DiagonAlleyAdjustStockRequestDTO;
import org.theleakycauldron.diagonalley.inventoryservice.dtos.DiagonAlleyStockResponseDTO;
import org.theleakycauldron.diagonalley.inventoryservice.entities.Stock;
import org.theleakycauldron.diagonalley.inventoryservice.exceptions.InsufficientStockException;
import org.theleakycauldron.diagonalley.inventoryservice.repositories.DiagonAlleyRDBStockRepository;
import org.theleakycauldron.diagonalley.inventoryservice.services.DiagonAlleyStockService;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductNotFoundException;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBProductRepository;

@Service
public class DiagonAlleyStockServiceImpl implements DiagonAlleyStockService {

    private final DiagonAlleyRDBStockRepository stockRepository;
    private final DiagonAlleyRDBProductRepository productRepository;
    private final TimeBasedReorderedGenerator timeBasedReorderedGenerator;

    public DiagonAlleyStockServiceImpl(
        DiagonAlleyRDBStockRepository stockRepository,
        DiagonAlleyRDBProductRepository productRepository,
        TimeBasedReorderedGenerator timeBasedReorderedGenerator
    ) {
        this.stockRepository = stockRepository;
        this.productRepository = productRepository;
        this.timeBasedReorderedGenerator = timeBasedReorderedGenerator;
    }

    @Override
    public DiagonAlleyStockResponseDTO getStock(UUID productId) {
        requireExistingProduct(productId);
        return toResponse(productId);
    }

    @Override
    public long getAvailableQuantity(String productId) {
        return quantityOf(parse(productId));
    }

    // Not transactional on purpose: each statement commits by itself, so a lost race on creating the
    // row cannot leave the caller's transaction unusable, and the quantity read afterwards is committed data
    @Override
    public DiagonAlleyStockResponseDTO adjustStock(UUID productId, DiagonAlleyAdjustStockRequestDTO request) {
        requireExistingProduct(productId);
        if (!applyChange(productId, request.getChange())) {
            throw new InsufficientStockException("Not enough stock to remove " + -request.getChange() + " of product " + productId);
        }
        return toResponse(productId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void createStock(UUID productId, long quantity) {
        stockRepository.save(newRow(productId, quantity));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean takeStock(UUID productId, int quantity) {
        if (quantity < 1) {
            throw new IllegalArgumentException("Quantity to take must be at least 1");
        }
        return applyChange(productId, -quantity);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void returnStock(UUID productId, int quantity) {
        if (quantity < 1) {
            throw new IllegalArgumentException("Quantity to return must be at least 1");
        }
        applyChange(productId, quantity);
    }

    // One conditional UPDATE decides. Only a product without a stock row and a positive change needs more.
    private boolean applyChange(UUID productId, long change) {
        if (stockRepository.addToQuantity(productId, change) == 1) {
            return true;
        }
        if (change < 0) {
            return false;
        }
        // No row (data from before stock existed): adding creates it
        try {
            stockRepository.saveAndFlush(newRow(productId, change));
            return true;
        } catch (DataIntegrityViolationException e) {
            // Another request created the row first (productId is unique)
            return stockRepository.addToQuantity(productId, change) == 1;
        }
    }

    private Stock newRow(UUID productId, long quantity) {
        LocalDateTime now = LocalDateTime.now();
        return Stock.builder()
                .uuid(timeBasedReorderedGenerator.generate())
                .productId(productId)
                .quantity(quantity)
                .isDeleted(false)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    private void requireExistingProduct(UUID productId) {
        productRepository.findByUuid(productId)
                .filter(product -> !product.isDeleted())
                .orElseThrow(() -> new ProductNotFoundException("Product not found"));
    }

    private long quantityOf(UUID productId) {
        return stockRepository.findQuantityByProductId(productId).orElse(0L);
    }

    private UUID parse(String productId) {
        try {
            return UUID.fromString(productId);
        } catch (IllegalArgumentException e) {
            throw new ProductNotFoundException("Product not found");
        }
    }

    private DiagonAlleyStockResponseDTO toResponse(UUID productId) {
        return DiagonAlleyStockResponseDTO.builder()
                .productId(productId.toString())
                .availableQuantity(quantityOf(productId))
                .build();
    }
}
