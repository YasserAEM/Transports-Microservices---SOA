package ma.mobility.carsharing;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Jeu de données initial figé, comme celui des partenaires : on ne le remplit que sur une base vide. */
@Component
class VehicleSeeder implements ApplicationRunner {
    private static final LocalDate DAY = LocalDate.of(2026, 11, 15);

    private final VehicleRepository vehicles;

    VehicleSeeder(VehicleRepository vehicles) {
        this.vehicles = vehicles;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (vehicles.count() > 0) {
            return;
        }
        vehicles.saveAll(List.of(
            vehicle("V1", "Casablanca", "Rabat", "08:00", "09:30", 12000, 3),
            vehicle("V2", "Casablanca", "Rabat", "14:00", "15:30", 9500, 2),
            vehicle("V3", "Rabat", "Casablanca", "18:00", "19:30", 10000, 2),
            vehicle("V4", "Casablanca", "Marrakech", "09:00", "12:30", 25000, 2),
            vehicle("V5", "Rabat", "Tanger", "10:00", "13:00", 22000, 1)));
    }

    private static Vehicle vehicle(String id, String origin, String destination, String departure,
                                   String arrival, long priceMinor, int available) {
        return new Vehicle(id, origin, destination, DAY, LocalTime.parse(departure),
            LocalTime.parse(arrival), priceMinor, available);
    }
}
