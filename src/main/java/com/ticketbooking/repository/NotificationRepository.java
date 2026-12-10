package com.ticketbooking.repository;

import com.ticketbooking.domain.Notification;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    List<Notification> findByUserIdOrderByCreatedAtDesc(String userId);

    boolean existsByOutboxEventId(UUID outboxEventId);
}
