package ma.mobility.notification;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/notifications")
class NotificationController {
    private final NotificationRepository notifications;

    NotificationController(NotificationRepository notifications) {
        this.notifications = notifications;
    }

    /** Les notifications d'une saga, ou les 50 dernières sans paramètre. */
    @GetMapping
    List<NotificationResponse> list(@RequestParam(required = false) String sagaId) {
        List<Notification> found = sagaId == null || sagaId.isBlank()
            ? notifications.findTop50ByOrderByCreatedAtDesc()
            : notifications.findBySagaIdOrderByCreatedAtAsc(sagaId);
        return found.stream().map(Notification::toResponse).toList();
    }
}
