package ma.mobility.gateway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {
    record TokenRequest(String username, String password) {}

    record TokenResponse(String accessToken, String tokenType, long expiresIn) {}

    private final TokenService tokens;
    private final GatewayProperties.Auth auth;

    AuthController(TokenService tokens, GatewayProperties properties) {
        this.tokens = tokens;
        this.auth = properties.getAuth();
    }

    @PostMapping("/v1/auth/token")
    TokenResponse token(@RequestBody(required = false) TokenRequest request) {
        if (request == null || isBlank(request.username()) || isBlank(request.password())) {
            throw new InvalidRequestException("username et password sont obligatoires");
        }
        // Les deux comparaisons sont toujours faites, et en temps constant, pour ne pas révéler lequel est faux.
        boolean userOk = same(auth.getUsername(), request.username());
        boolean passwordOk = same(auth.getPassword(), request.password());
        if (!(userOk & passwordOk)) {
            throw new InvalidCredentialsException();
        }
        TokenService.Token token = tokens.issue(request.username());
        return new TokenResponse(token.value(), "Bearer", token.expiresInSeconds());
    }

    /** Sonde de santé publique : permet de vérifier que la gateway répond sans jeton. */
    @GetMapping("/v1/health")
    Map<String, String> health() {
        return Map.of("status", "UP");
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean same(String expected, String given) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }
}
