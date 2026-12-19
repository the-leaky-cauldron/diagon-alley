package org.theleakycauldron.diagonalley.inventoryservice.services.implementations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.theleakycauldron.diagonalley.inventoryservice.dtos.DiagonAlleyAdjustStockRequestDTO;
import org.theleakycauldron.diagonalley.inventoryservice.entities.Stock;
import org.theleakycauldron.diagonalley.inventoryservice.repositories.DiagonAlleyRDBStockRepository;
import org.theleakycauldron.diagonalley.productservice.entities.ProductJpaEntity;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductNotFoundException;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBProductRepository;

import com.fasterxml.uuid.Generators;

class DiagonAlleyStockServiceImplTests {

    private final UUID productId = UUID.randomUUID();

    private DiagonAlleyRDBStockRepository stockRepository;
    private DiagonAlleyRDBProductRepository productRepository;
    private DiagonAlleyStockServiceImpl service;

    @BeforeEach
    void setUp() {
        stockRepository = mock(DiagonAlleyRDBStockRepository.class);
        productRepository = mock(DiagonAlleyRDBProductRepository.class);
        service = new DiagonAlleyStockServiceImpl(stockRepository, productRepository, Generators.timeBasedReorderedGenerator());
        when(productRepository.findByUuid(productId)).thenReturn(Optional.of(ProductJpaEntity.builder().uuid(productId).build()));
    }

    @Test
    void takeStock_whenTheUpdateChangesNoRow_returnsFalseAndCreatesNothing() {
        when(stockRepository.addToQuantity(productId, -3)).thenReturn(0);

        assertFalse(service.takeStock(productId, 3));

        verify(stockRepository, never()).saveAndFlush(any());
    }

    @Test
    void takeStock_whenTheUpdateChangesTheRow_returnsTrue() {
        when(stockRepository.addToQuantity(productId, -3)).thenReturn(1);

        assertTrue(service.takeStock(productId, 3));
    }

    @Test
    void returnStock_toAProductWithoutARow_createsTheRowWithThatQuantity() {
        when(stockRepository.addToQuantity(productId, 2)).thenReturn(0);

        service.returnStock(productId, 2);

        ArgumentCaptor<Stock> created = ArgumentCaptor.forClass(Stock.class);
        verify(stockRepository).saveAndFlush(created.capture());
        assertEquals(productId, created.getValue().getProductId());
        assertEquals(2, created.getValue().getQuantity());
    }

    @Test
    void adjustStock_whenAnotherRequestCreatedTheRowFirst_addsToThatRow() {
        when(stockRepository.addToQuantity(productId, 4)).thenReturn(0).thenReturn(1);
        when(stockRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate productId"));
        when(stockRepository.findQuantityByProductId(productId)).thenReturn(Optional.of(9L));

        var response = service.adjustStock(productId, new DiagonAlleyAdjustStockRequestDTO(4));

        assertEquals(9, response.getAvailableQuantity());
        verify(stockRepository, times(2)).addToQuantity(productId, 4);
    }

    @Test
    void adjustStock_forADeletedProduct_throwsAndChangesNothing() {
        when(productRepository.findByUuid(productId))
                .thenReturn(Optional.of(ProductJpaEntity.builder().uuid(productId).isDeleted(true).build()));

        assertThrows(ProductNotFoundException.class, () -> service.adjustStock(productId, new DiagonAlleyAdjustStockRequestDTO(1)));

        verify(stockRepository, never()).addToQuantity(any(), anyLong());
    }

    @Test
    void takeAndReturnStock_withAQuantityBelowOne_areRefused() {
        assertThrows(IllegalArgumentException.class, () -> service.takeStock(productId, 0));
        assertThrows(IllegalArgumentException.class, () -> service.returnStock(productId, -1));

        verify(stockRepository, never()).addToQuantity(any(), anyLong());
    }
}
