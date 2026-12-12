package ma.mobility.orchestrator;

import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class OrchestratorApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrchestratorApplication.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    /** Pool dédié à l'exécution des sagas (hors des threads de requêtes HTTP). */
    @Bean(destroyMethod = "shutdown")
    ExecutorService sagaExecutor() {
        return Executors.newFixedThreadPool(4);
    }
}
