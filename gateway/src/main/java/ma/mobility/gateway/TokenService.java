package ma.mobility.gateway;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

/** Émet les jetons JWT signés (HS256) que la gateway vérifiera ensuite sur chaque requête. */
@Service
class TokenService {
    record Token(String value, long expiresInSeconds) {}

    private final JwtEncoder encoder;
    private final GatewayProperties.Auth auth;
    private final Clock clock;

    TokenService(JwtEncoder encoder, GatewayProperties properties, Clock clock) {
        this.encoder = encoder;
        this.auth = properties.getAuth();
        this.clock = clock;
    }

    Token issue(String subject) {
        Instant now = clock.instant();
        Duration ttl = auth.getTtl();
        JwtClaimsSet claims = JwtClaimsSet.builder()
            .issuer(auth.getIssuer())
            .subject(subject)
            .issuedAt(now)
            .expiresAt(now.plus(ttl))
            .claim("scope", "booking")
            .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        String value = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new Token(value, ttl.toSeconds());
    }
}
