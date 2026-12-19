package org.theleakycauldron.diagonalley.cartservice.dtos;

import jakarta.validation.constraints.NotBlank;
import lombok.*;

@Builder
@Getter
@Setter
public class DiagonAlleyRemoveItemFromCartRequestDTO {
    
    @NotBlank
    private String productId;

}
