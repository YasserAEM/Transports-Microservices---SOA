package ma.mobility.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

class TokenServiceTest {
    private static final SecretKey KEY =
        new SecretKeySpec("unit-secret-unit-secret-unit-secret-1".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

    @Test
    void tokenCarriesSubjectIssuerAndExpiry() {
        GatewayProperties properties = new GatewayProperties();
        properties.getAuth().setTtl(Duration.ofMinutes(15));
        Clock clock = Clock.fixed(Instant.parse("2030-01-01T10:00:00Z"), ZoneOffset.UTC);
        TokenService service = new TokenService(new NimbusJwtEncoder(new ImmutableSecret<>(KEY)), properties, clock);

        TokenService.Token token = service.issue("alice");

        assertEquals(900, token.expiresInSeconds());
        // Le décodeur de test ne contrôle pas la date : le jeton est fixé en 2030, la signature suffit ici.
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(KEY).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(jwt -> org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success());
        Jwt jwt = decoder.decode(token.value());
        assertEquals("alice", jwt.getSubject());
        assertEquals("https://gateway.mobility.local", jwt.getClaimAsString("iss"));
        assertEquals(Instant.parse("2030-01-01T10:15:00Z"), jwt.getExpiresAt());
    }

    @Test
    void shortSecretIsRefusedAtStartup() {
        GatewayProperties properties = new GatewayProperties();
        properties.getAuth().setSecret("trop-court");
        assertThrows(IllegalStateException.class, () -> new SecurityConfiguration().jwtKey(properties));
    }
}
