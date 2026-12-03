package ma.mobility.carsharing;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface VehicleRepository extends JpaRepository<Vehicle, String> {
    List<Vehicle> findByOriginIgnoreCaseAndDestinationIgnoreCaseAndServiceDateOrderByDepartureTime(
        String origin, String destination, LocalDate serviceDate);

    /** Décrémente le stock de façon atomique : renvoie 0 si le stock est insuffisant. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Vehicle v set v.available = v.available - :quantity "
        + "where v.id = :id and v.available >= :quantity")
    int take(@Param("id") String id, @Param("quantity") int quantity);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Vehicle v set v.available = v.available + :quantity where v.id = :id")
    int release(@Param("id") String id, @Param("quantity") int quantity);
}
