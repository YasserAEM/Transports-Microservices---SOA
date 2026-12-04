package ma.mobility.notification;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface NotificationRepository extends JpaRepository<Notification, String> {
    boolean existsByEventId(String eventId);

    List<Notification> findBySagaIdOrderByCreatedAtAsc(String sagaId);

    List<Notification> findTop50ByOrderByCreatedAtDesc();
}
