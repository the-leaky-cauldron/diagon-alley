package org.theleakycauldron.diagonalley.inventoryservice.dtos;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@AllArgsConstructor
@NoArgsConstructor
public class DiagonAlleyAdjustStockRequestDTO {

    @NotNull
    @Min(-1_000_000)
    @Max(1_000_000)
    private Integer change;

    @AssertTrue(message = "change must not be 0")
    private boolean isChangeNotZero() {
        return change == null || change != 0;
    }

}
