package ma.mobility.gateway;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuration de la gateway : compte de démo, secret JWT, adresses des services et délais maximums. */
@ConfigurationProperties(prefix = "gateway")
public class GatewayProperties {
    private final Auth auth = new Auth();
    private final Upstreams upstreams = new Upstreams();
    private Duration connectTimeout = Duration.ofSeconds(2);
    private Duration readTimeout = Duration.ofSeconds(10);
    /** Délai maximum accordé à chaque fournisseur pendant une recherche. */
    private Duration searchTimeout = Duration.ofSeconds(3);

    public Auth getAuth() {
        return auth;
    }

    public Upstreams getUpstreams() {
        return upstreams;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    public Duration getSearchTimeout() {
        return searchTimeout;
    }

    public void setSearchTimeout(Duration searchTimeout) {
        this.searchTimeout = searchTimeout;
    }

    public static class Auth {
        private String username = "demo";
        private String password = "demo";
        /** Clé HMAC-SHA256 : 32 caractères au minimum. En dehors de la démo, elle vient de l'environnement. */
        private String secret;
        private Duration ttl = Duration.ofMinutes(15);
        private String issuer = "https://gateway.mobility.local";

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret;
        }

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            this.issuer = issuer;
        }
    }

    public static class Upstreams {
        private String rail = "http://localhost:8082";
        private String air = "http://localhost:8083";
        private String carsharing = "http://localhost:8084";
        private String pricing = "http://localhost:8085";
        private String booking = "http://localhost:8086";
        private String notification = "http://localhost:8087";
        /** Orchestrateur de saga (personne C) : reçoit les réservations. */
        private String orchestrator = "http://localhost:8090";

        public String getRail() {
            return rail;
        }

        public void setRail(String rail) {
            this.rail = rail;
        }

        public String getAir() {
            return air;
        }

        public void setAir(String air) {
            this.air = air;
        }

        public String getCarsharing() {
            return carsharing;
        }

        public void setCarsharing(String carsharing) {
            this.carsharing = carsharing;
        }

        public String getPricing() {
            return pricing;
        }

        public void setPricing(String pricing) {
            this.pricing = pricing;
        }

        public String getBooking() {
            return booking;
        }

        public void setBooking(String booking) {
            this.booking = booking;
        }

        public String getNotification() {
            return notification;
        }

        public void setNotification(String notification) {
            this.notification = notification;
        }

        public String getOrchestrator() {
            return orchestrator;
        }

        public void setOrchestrator(String orchestrator) {
            this.orchestrator = orchestrator;
        }
    }
}
