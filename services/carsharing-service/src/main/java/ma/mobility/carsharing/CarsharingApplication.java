package ma.mobility.carsharing;

import java.time.Clock;
import ma.mobility.idempotency.JournalConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

// Le journal d'idempotence déclare son propre @EntityScan et @EnableJpaRepositories :
// ceux du service s'y ajoutent, ils ne les remplacent pas.
@Import(JournalConfiguration.class)
@EntityScan(basePackageClasses = Vehicle.class)
@EnableJpaRepositories(basePackageClasses = VehicleRepository.class)
@SpringBootApplication
public class CarsharingApplication {
    public static void main(String[] args) {
        SpringApplication.run(CarsharingApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
