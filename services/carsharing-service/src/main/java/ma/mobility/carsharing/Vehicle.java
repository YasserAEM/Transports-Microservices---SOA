package ma.mobility.carsharing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalTime;

/** Un véhicule d'autopartage proposé sur un trajet et une date. {@code available} est le stock restant. */
@Entity
@Table(name = "vehicles")
class Vehicle {
    @Id
    private String id;
    @Column(nullable = false)
    private String origin;
    @Column(nullable = false)
    private String destination;
    @Column(nullable = false)
    private LocalDate serviceDate;
    @Column(nullable = false)
    private LocalTime departureTime;
    @Column(nullable = false)
    private LocalTime arrivalTime;
    @Column(nullable = false)
    private long priceMinor;
    @Column(nullable = false)
    private int available;

    protected Vehicle() {}

    Vehicle(String id, String origin, String destination, LocalDate serviceDate,
            LocalTime departureTime, LocalTime arrivalTime, long priceMinor, int available) {
        this.id = id;
        this.origin = origin;
        this.destination = destination;
        this.serviceDate = serviceDate;
        this.departureTime = departureTime;
        this.arrivalTime = arrivalTime;
        this.priceMinor = priceMinor;
        this.available = available;
    }

    String getId() { return id; }
    String getOrigin() { return origin; }
    String getDestination() { return destination; }
    LocalDate getServiceDate() { return serviceDate; }
    LocalTime getDepartureTime() { return departureTime; }
    LocalTime getArrivalTime() { return arrivalTime; }
    long getPriceMinor() { return priceMinor; }
    int getAvailable() { return available; }
}
