package ma.mobility.airbridge;

import ma.mobility.idempotency.JournalConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@Import(JournalConfiguration.class)
@SpringBootApplication
public class AirBridgeApplication {
    public static void main(String[] args) {
        SpringApplication.run(AirBridgeApplication.class, args);
    }
}
