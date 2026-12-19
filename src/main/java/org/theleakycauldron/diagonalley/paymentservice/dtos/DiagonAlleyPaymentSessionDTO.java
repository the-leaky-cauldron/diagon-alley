package org.theleakycauldron.diagonalley.paymentservice.dtos;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Builder
@AllArgsConstructor
@Getter
public class DiagonAlleyPaymentSessionDTO {
    private String sessionId;
    private String paymentLink;
}
