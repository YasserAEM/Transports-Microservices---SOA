package ma.mobility.orchestrator;

import java.util.regex.Pattern;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Échec forcé pour les démonstrations : l'en-tête {@code X-Demo-Fail-At: CONFIRM_AIR} fait refuser le confirm du vol
 * par l'orchestrateur lui-même (jamais par un système legacy). Actif uniquement avec le profil Spring {@code demo} ;
 * sans ce profil, l'en-tête est ignoré.
 */
@Component
class DemoMode {
    static final String HEADER = "X-Demo-Fail-At";
    private static final Pattern VALID = Pattern.compile("(HOLD|CONFIRM)_(RAIL|AIR|CAR)");

    private final boolean enabled;

    DemoMode(Environment environment) {
        this.enabled = environment.acceptsProfiles(Profiles.of("demo"));
    }

    boolean enabled() {
        return enabled;
    }

    static boolean isValid(String value) {
        return value != null && VALID.matcher(value).matches();
    }
}
