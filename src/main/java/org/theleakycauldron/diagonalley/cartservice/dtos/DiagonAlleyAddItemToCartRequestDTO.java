package org.theleakycauldron.diagonalley.cartservice.dtos;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Getter
@Setter
@AllArgsConstructor
public class DiagonAlleyAddItemToCartRequestDTO {
    
    @NotBlank
    private String productUuid;
    @Min(1)
    private int quantity;

}
