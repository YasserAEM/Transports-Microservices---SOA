package ma.mobility.gateway;

/** Un préfixe de chemin de la gateway, le service qui le traite et son adresse de base. */
record Route(String prefix, String service, String baseUrl) {
    boolean matches(String path) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }
}
