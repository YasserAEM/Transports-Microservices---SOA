package ma.mobility.carsharing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Maintien temporaire d'un ou plusieurs véhicules, puis réservation ferme une fois confirmé. */
@Entity
@Table(name = "car_holds")
class CarHold {
    enum Status { HELD, CONFIRMED, CANCELLED, EXPIRED }

    @Id
    private String holdId;
    @Column(nullable = false)
    private String vehicleId;
    @Column(nullable = false)
    private int quantity;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;
    @Column(unique = true)
    private String bookingRef;
    @Column(nullable = false)
    private Instant createdAt;
    @Column(nullable = false)
    private Instant expiresAt;

    protected CarHold() {}

    CarHold(String holdId, String vehicleId, int quantity, Instant createdAt, Instant expiresAt) {
        this.holdId = holdId;
        this.vehicleId = vehicleId;
        this.quantity = quantity;
        this.status = Status.HELD;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    String getHoldId() { return holdId; }
    String getVehicleId() { return vehicleId; }
    int getQuantity() { return quantity; }
    Status getStatus() { return status; }
    String getBookingRef() { return bookingRef; }
    Instant getExpiresAt() { return expiresAt; }
}
