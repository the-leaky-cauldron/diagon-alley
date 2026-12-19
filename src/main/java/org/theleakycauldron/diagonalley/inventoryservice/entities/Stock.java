package org.theleakycauldron.diagonalley.inventoryservice.entities;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.theleakycauldron.diagonalley.commons.basemodels.BaseModel;

/**
 * The available quantity of one product. It is a table of its own, so that saving a product never
 * writes an old quantity back. The quantity is only changed by conditional updates in the repository.
 */
@Entity
@SuperBuilder
@AllArgsConstructor
@NoArgsConstructor
@Getter
@Setter
@Table(name = "stock")
public class Stock extends BaseModel {

    @Column(nullable = false, unique = true)
    private UUID productId;
    @Column(nullable = false)
    private long quantity;
}
