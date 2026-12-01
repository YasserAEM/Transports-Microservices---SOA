package ma.mobility.idempotency;

import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

@Configuration(proxyBeanMethods = false)
@EntityScan(basePackageClasses = ProcessedRequest.class)
@EnableJpaRepositories(basePackageClasses = RequestRepository.class)
@Import(RequestJournal.class)
public class JournalConfiguration {}
