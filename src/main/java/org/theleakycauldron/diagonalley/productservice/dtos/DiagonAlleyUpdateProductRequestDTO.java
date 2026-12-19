package org.theleakycauldron.diagonalley.productservice.dtos;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.SuperBuilder;

import org.theleakycauldron.diagonalley.commons.annotations.ValidURL;
import org.theleakycauldron.diagonalley.dtos.DiagonAlleyResponseDTO;

import java.util.List;
import java.util.UUID;

/**
 * @author: Vijaysurya Mandala
 * @github: github/mandalavijaysurya (<a href="https://www.github.com/mandalavijaysurya"> Github</a>)
 */

@SuperBuilder
@Getter
@AllArgsConstructor
@NoArgsConstructor
public class DiagonAlleyUpdateProductRequestDTO extends  DiagonAlleyResponseDTO{
    private String name;
    private UUID uuid;
    private String description;
    private String manufacturer;
    private String productCategory;
    // 0 means "not given" for both
    @PositiveOrZero
    private double price;
    @DecimalMin("0")
    @DecimalMax(value = "100", inclusive = false)
    private double discount;
    @ValidURL
    private String imageUrl;
    private List<String> tags;
    public double rating;
}
