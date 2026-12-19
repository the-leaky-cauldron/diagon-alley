package org.theleakycauldron.diagonalley.outboxservice.services;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.theleakycauldron.diagonalley.outboxservice.dtos.OutboxEventDTO;
import org.theleakycauldron.diagonalley.outboxservice.entities.Outbox;
import org.theleakycauldron.diagonalley.outboxservice.exceptions.OutboxNotExistsException;
import org.theleakycauldron.diagonalley.outboxservice.repositories.DiagonAlleyRDBOutboxRepository;

class DiagonAlleyOutboxEventPublisherTests {

    private DiagonAlleyRDBOutboxRepository outboxRepository;
    private ApplicationEventPublisher eventPublisher;
    private DiagonAlleyOutboxEventPublisher publisher;

    @BeforeEach
    void setUp() {
        outboxRepository = mock(DiagonAlleyRDBOutboxRepository.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        publisher = new DiagonAlleyOutboxEventPublisher(outboxRepository);
        publisher.setApplicationEventPublisher(eventPublisher);
    }

    @Test
    void publishOutboxEvent_publishesCreateEventForStoredRow() {
        Outbox outbox = Outbox.builder().id(7L).build();
        when(outboxRepository.findById(7L)).thenReturn(Optional.of(outbox));

        publisher.publishOutboxEvent(outbox);

        OutboxEventDTO event = capturedEvent();
        assertSame(outbox, event.getOutbox());
        assertFalse(event.isUpdated());
        assertFalse(event.isDeleted());
    }

    @Test
    void publishOutboxEvent_throwsWhenRowIsMissing() {
        Outbox outbox = Outbox.builder().id(7L).build();
        when(outboxRepository.findById(7L)).thenReturn(Optional.empty());

        assertThrows(OutboxNotExistsException.class, () -> publisher.publishOutboxEvent(outbox));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void publishOutboxUpdateEvent_publishesUpdateEventAndMarksRowUnsent() {
        UUID uuid = UUID.randomUUID();
        Outbox outbox = Outbox.builder().uuid(uuid).isPersisted(true).build();
        when(outboxRepository.findByUuid(uuid)).thenReturn(Optional.of(outbox));

        publisher.publishOutboxUpdateEvent(uuid);

        OutboxEventDTO event = capturedEvent();
        assertSame(outbox, event.getOutbox());
        assertTrue(event.isUpdated());
        assertFalse(event.isDeleted());
        assertFalse(outbox.isPersisted());
    }

    @Test
    void publishOutboxUpdateEvent_throwsWhenRowIsMissing() {
        UUID uuid = UUID.randomUUID();
        when(outboxRepository.findByUuid(uuid)).thenReturn(Optional.empty());

        assertThrows(OutboxNotExistsException.class, () -> publisher.publishOutboxUpdateEvent(uuid));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    @Test
    void publishOutboxDeleteEvent_publishesDeleteEventAndMarksRowUnsent() {
        UUID uuid = UUID.randomUUID();
        Outbox outbox = Outbox.builder().uuid(uuid).isPersisted(true).build();
        when(outboxRepository.findByUuid(uuid)).thenReturn(Optional.of(outbox));

        publisher.publishOutboxDeleteEvent(uuid);

        OutboxEventDTO event = capturedEvent();
        assertSame(outbox, event.getOutbox());
        assertTrue(event.isDeleted());
        assertFalse(event.isUpdated());
        assertFalse(outbox.isPersisted());
    }

    @Test
    void publishOutboxDeleteEvent_throwsWhenRowIsMissing() {
        UUID uuid = UUID.randomUUID();
        when(outboxRepository.findByUuid(uuid)).thenReturn(Optional.empty());

        assertThrows(OutboxNotExistsException.class, () -> publisher.publishOutboxDeleteEvent(uuid));
        verify(eventPublisher, never()).publishEvent(any(Object.class));
    }

    private OutboxEventDTO capturedEvent() {
        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(captor.capture());
        return (OutboxEventDTO) captor.getValue();
    }
}
