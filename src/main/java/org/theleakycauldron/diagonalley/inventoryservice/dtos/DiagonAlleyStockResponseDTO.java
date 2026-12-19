package org.theleakycauldron.diagonalley.inventoryservice.dtos;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Builder
@Setter
@Getter
@AllArgsConstructor
@NoArgsConstructor
public class DiagonAlleyStockResponseDTO {

    private String productId;
    private long availableQuantity;

}
