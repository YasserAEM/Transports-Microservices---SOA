package ma.mobility.carsharing;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface CarHoldRepository extends JpaRepository<CarHold, String> {
    Optional<CarHold> findByHoldIdAndStatus(String holdId, CarHold.Status status);

    Optional<CarHold> findByBookingRefAndStatus(String bookingRef, CarHold.Status status);

    List<CarHold> findByStatusAndExpiresAtBefore(CarHold.Status status, Instant limit);

    /** Transition atomique : une seule transaction concurrente obtient 1, les autres 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CarHold h set h.status = :next where h.holdId = :id and h.status = :previous")
    int transition(@Param("id") String id, @Param("previous") CarHold.Status previous,
                   @Param("next") CarHold.Status next);

    /** HELD vers CONFIRMED, seulement si le maintien n'est pas expiré. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CarHold h set h.status = :confirmed, h.bookingRef = :ref "
        + "where h.holdId = :id and h.status = :held and h.expiresAt > :now")
    int confirm(@Param("id") String id, @Param("held") CarHold.Status held,
                @Param("confirmed") CarHold.Status confirmed, @Param("ref") String ref,
                @Param("now") Instant now);
}
