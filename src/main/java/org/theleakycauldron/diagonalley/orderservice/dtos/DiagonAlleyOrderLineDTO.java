package org.theleakycauldron.diagonalley.orderservice.dtos;

/** One line of an order as stored: what to give back when the order ends unpaid. */
public record DiagonAlleyOrderLineDTO(String productId, Integer quantity) {
}
