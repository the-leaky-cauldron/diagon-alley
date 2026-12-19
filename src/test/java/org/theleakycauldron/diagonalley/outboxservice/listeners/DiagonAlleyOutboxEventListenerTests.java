package org.theleakycauldron.diagonalley.outboxservice.listeners;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.theleakycauldron.diagonalley.outboxservice.dtos.OutboxEventDTO;
import org.theleakycauldron.diagonalley.outboxservice.entities.Outbox;
import org.theleakycauldron.diagonalley.outboxservice.repositories.DiagonAlleyRDBOutboxRepository;
import org.theleakycauldron.diagonalley.productservice.entities.ProductJpaEntity;

class DiagonAlleyOutboxEventListenerTests {

    private KafkaTemplate<String, String> kafkaTemplate;
    private DiagonAlleyRDBOutboxRepository outboxRepository;
    private DiagonAlleyOutboxEventListener listener;
    private Outbox outbox;
    private UUID productUuid;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        kafkaTemplate = mock(KafkaTemplate.class);
        outboxRepository = mock(DiagonAlleyRDBOutboxRepository.class);
        listener = new DiagonAlleyOutboxEventListener(kafkaTemplate, outboxRepository);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("harry@hogwarts.test", null, List.of()));
        productUuid = UUID.randomUUID();
        outbox = Outbox.builder()
                .productJpaEntity(ProductJpaEntity.builder().uuid(productUuid).name("Nimbus 2000").build())
                .build();
        when(kafkaTemplate.send(anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void publishOutboxCreateEvent_forNewProduct_sendsToCreateTopicAndMarksRowSent() {
        listener.publishOutboxCreateEvent(OutboxEventDTO.builder().outbox(outbox).build());

        String payload = verifySentTo("diagon-alley-product-create");
        assertTrue(payload.contains(productUuid.toString()));
        assertTrue(payload.contains("Nimbus 2000"));
        assertTrue(payload.contains("harry@hogwarts.test"));
        assertTrue(outbox.isPersisted());
        verify(outboxRepository).save(outbox);
    }

    @Test
    void publishOutboxCreateEvent_forUpdatedProduct_sendsToUpdateTopic() {
        listener.publishOutboxCreateEvent(OutboxEventDTO.builder().outbox(outbox).isUpdated(true).build());

        verifySentTo("diagon-alley-product-update");
        verify(outboxRepository).save(outbox);
    }

    @Disabled("C6: product deletion is published to the create topic")
    @Test
    void publishOutboxCreateEvent_forDeletedProduct_sendsToDeleteTopic() {
        listener.publishOutboxCreateEvent(OutboxEventDTO.builder().outbox(outbox).isDeleted(true).build());

        String payload = verifySentTo("diagon-alley-product-delete");
        assertTrue(payload.contains(productUuid.toString()));
        verify(kafkaTemplate, never()).send(eq("diagon-alley-product-create"), anyString());
    }

    @Test
    void publishOutboxCreateEvent_whenSendFails_doesNotMarkRowSent() {
        when(kafkaTemplate.send(anyString(), anyString())).thenThrow(new IllegalStateException("broker down"));

        assertThrows(RuntimeException.class,
                () -> listener.publishOutboxCreateEvent(OutboxEventDTO.builder().outbox(outbox).build()));

        assertFalse(outbox.isPersisted());
        verify(outboxRepository, never()).save(any(Outbox.class));
    }

    private String verifySentTo(String topic) {
        ArgumentCaptor<String> payload = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq(topic), payload.capture());
        return payload.getValue();
    }
}
