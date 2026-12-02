# Passation de la phase A

Le point d’entrée commun est [Provider v1](api/provider-v1.yaml). Les deux bridges sont opérationnels indépendamment. Le [README](../README.md) contient le démarrage et une démonstration exécutable depuis l’hôte.

## Membre B — intégrer un service Spring Boot

### Ajouter un module au réacteur

1. Créer le répertoire du futur service et son POM. Pour un module situé deux niveaux sous la racine, reprendre le parent `ma.mobility:mobility-platform:1.0.0-SNAPSHOT` et le `relativePath` `../../pom.xml`. Ajuster ce chemin selon l’emplacement choisi.
2. Ajouter le chemin du module dans `<modules>` du POM racine. Les deux partenaires fournis possèdent leurs propres POM hors réacteur.
3. Déclarer la dépendance `ma.mobility:canonical-model`. Le parent en gère la version. Pour un exécutable REST, reprendre le starter web et le plugin Spring Boot d’un bridge. Compiler depuis la racine avec `mvn -pl chemin/du/module -am verify`, puis `mvn clean verify` pour le réacteur complet.
4. Les Dockerfiles des deux bridges construisent depuis la racine. Maven lit **tous les POM déclarés** avant de sélectionner les projets avec `-pl`. Ajouter le POM du nouveau module aux instructions `COPY` de chacun de ces Dockerfiles et aux exceptions de leurs `Dockerfile.dockerignore`. Copier aussi les sources des modules dont le service construit dépend. Vérifier les deux images existantes en plus de la nouvelle.

### Implémenter Provider v1 pour l’autopartage

Le futur carsharing-service doit exposer les quatre opérations HTTP du même contrat avec le mode `CAR`. L’interface Java `MobilityProvider` définit les opérations métier. Les DTO du paquet `ma.mobility.canonical` donnent la représentation commune. Le contrôleur et le stockage du futur service devront également appliquer les règles HTTP et d’idempotence.

| Opération | Entrée | Succès |
|---|---|---|
| GET `/v1/offers` | origin, destination et date calendaire AAAA-MM-JJ | 200, liste de `Offer`, éventuellement vide |
| POST `/v1/holds` | clé obligatoire non blanche, `HoldRequest(offerId, quantity)`, quantité entière positive | 200, `HoldResponse(holdId)` |
| POST `/v1/holds/{holdId}/confirm` | holdId opaque, clé de corrélation facultative | 200, `ConfirmResponse(bookingRef)` |
| POST `/v1/bookings/{reference}/cancel` | référence du maintien ou de la réservation | 204, corps vide, y compris pour une annulation répétée |

Conserver le fournisseur d’origine avec chaque référence. Exprimer le prix en centimes de MAD, les horodatages avec décalage et les erreurs avec `ErrorResponse(code, message)`. Le journal technique des bridges est une implémentation disponible. La conformité du nouveau service se vérifie par le comportement HTTP décrit dans le contrat et dans le tableau d’erreurs ci-dessous.

### Exemple de recherche depuis le réseau Compose

Dans une méthode d’un futur service Spring Boot utilisant le starter web, injecter un `org.springframework.web.client.RestClient.Builder`. Ces deux recherches lisent les offres de deux tronçons successifs. Elles ne réservent aucune place.

```java
// Imports : ma.mobility.canonical.Offer et org.springframework.web.client.RestClient
void rechercherCorrespondance(RestClient.Builder builder) {
    var client = builder.build();
    var chemin = "/v1/offers?origin={origine}&destination={destination}&date={date}";
    var date = "2026-11-15";

    Offer[] trains = client.get().uri("http://rail-bridge:8080" + chemin,
            "Casablanca", "Rabat", date).retrieve().body(Offer[].class);
    Offer[] vols = client.get().uri("http://air-bridge:8080" + chemin,
            "Rabat", "Paris", date).retrieve().body(Offer[].class);
    // Chaque tableau contient les offres de son tronçon.
}
```

Pour le déploiement, fournir les URL par configuration. Compose attache les services à son réseau par défaut nommé `mobilite-net`. Utiliser le nom du service et son port conteneur. Les ports **hôte** déjà utilisés sont 1050, 8081, 8082, 8083 et 16686. Plusieurs services peuvent écouter sur 8080 dans leurs conteneurs respectifs. Jaeger reçoit OTLP en interne sur 4318. Attribuer un volume propre à tout nouveau service persistant.

Pour instrumenter le service, reprendre le téléchargement versionné et le SHA-256 de l’agent dans le Dockerfile, démarrer la JVM avec `-javaagent:/app/opentelemetry-javaagent.jar` avant `-jar`, hériter de `<<: *otel` dans l’environnement Compose et définir un `OTEL_SERVICE_NAME` distinct. Le client HTTP instrumenté propage le contexte W3C. Vérifier que les spans client et serveur du futur appel partagent le traceId. [Guide OpenTelemetry et Jaeger](observability.md)

## Membre C — orchestrer le cycle de réservation

La recherche fournit un instantané du stock. Un hold réussi soustrait la quantité et maintient les places pendant **10 minutes**. Les partenaires récupèrent les maintiens expirés lors des appels de recherche, maintien ou confirmation. Une confirmation à temps consomme le hold et produit un bookingRef. Pour compenser, annuler un maintien actif par **holdId**, ou une réservation confirmée par **bookingRef**. L’ancien holdId devient inconnu après confirmation. Une annulation sur une référence inconnue peut donc répondre 204 sans libérer une réservation confirmée.

Persister avant l’envoi l’identité de l’étape, le fournisseur, la clé de hold, l’offerId et la quantité. Après chaque succès, conserver immédiatement la référence reçue. Générer une clé par intention de maintien et la réutiliser à l’identique sur ce bridge pour chaque reprise. Pour confirm, l’identité est le holdId, même si l’en-tête facultatif change. Le rejeu d’un succès renvoie la référence historique après expiration, annulation ou recréation du bridge avec son volume. Il ne remet aucune place en maintien et ne prolonge aucun délai.

| HTTP et code | Interprétation exacte | Action de la saga |
|---|---|---|
| 400 INVALID_REQUEST | Saisie, en-tête ou corps invalide. | Corriger la demande. |
| 409 NOT_AVAILABLE | Refus métier reconnu et mémorisé pour ce hold ou cette confirmation, par exemple stock insuffisant ou maintien expiré. | Clore cette tentative et compenser les engagements déjà connus. Le rejeu restitue le refus. |
| 409 IDEMPOTENCY_CONFLICT | Sur ce bridge, la clé du hold désigne déjà une autre combinaison offerId/quantité. | Retrouver la demande initiale et corriger la corrélation. Une nouvelle clé engage une nouvelle opération. |
| 409 REQUEST_IN_PROGRESS | Une demande de même identité possède déjà la ligne en cours dans le journal. | Attendre puis rejouer la même identité avec les mêmes paramètres, dans une fenêtre bornée. |
| 503 PROVIDER_UNAVAILABLE | Sur search ou cancel, le bridge ne dispose pas d’une réponse exploitable du partenaire. Pour cancel, la perte de réponse peut suivre l’annulation effective. | Réessayer la recherche ou rejouer l’annulation avec la même référence. Garder la compensation en attente jusqu’à résolution. |
| 503 JOURNAL_UNAVAILABLE | Cette tentative n’a pas pu accéder à sa ligne avant envoi. Un autre appel a pu obtenir la même identité. | Attendre le rétablissement du journal puis reprendre avec l’identité et les paramètres initiaux. |
| 503 OUTCOME_UNCERTAIN | Le bridge ne peut établir l’issue du hold ou de la confirmation. Le partenaire a pu l’appliquer. | Suspendre l’étape, conserver références, clé et contexte de trace, et rapprocher les éléments disponibles avec le partenaire avant de décider de poursuivre ou compenser. |

### Pannes, réconciliation et politiques de reprise

Le journal H2 inscrit `IN_PROGRESS` avant l’appel distant et enregistre son résultat ensuite. Une panne entre ces deux écritures, même avant l’envoi, peut laisser une ligne inachevée. Au démarrage, le bridge classe ces lignes en `UNCERTAIN`. Un rejeu dans cet état renvoie le même diagnostic sans renvoyer la mutation. Une panne après exécution distante peut ainsi laisser une réservation sans référence locale. Les bridges **ne garantissent pas l’exécution exactement une fois**. Une perte du volume supprime aussi la mémoire des opérations.

Un résultat incertain ne constitue pas un refus métier certain. Geler la décision pour ce tronçon. Pour une confirmation incertaine, un 204 d’annulation obtenu avec le seul holdId ne prouve pas que la réservation éventuelle a été libérée. Provider v1 ne propose aucune consultation par clé. La réconciliation peut nécessiter un examen manuel des journaux et des références côté partenaire.

Pour les futures politiques Retry et CircuitBreaker, classifier d’abord l’opération et le code. Borner le nombre d’essais et l’attente avec un délai croissant compatible avec les dix minutes. Conserver l’identité lors d’un timeout HTTP sans réponse. Éviter les retries superposés dans plusieurs couches. Un circuit ouvert diffère un appel et laisse intacte l’issue des tentatives précédentes. Les refus métier et les conflits de clé ne mesurent pas la santé du partenaire. Une politique générique sur tous les 409 ou tous les 503 risquerait d’engager des places en double.

## Recette du membre B sur son clone

1. Vérifier Java 17 avec `mvn -version`, exécuter `mvn clean verify`, puis construire et démarrer les cinq services selon le README. Relever tout besoin de proxy ou échec de téléchargement sur la nouvelle machine.
2. Obtenir quatre contrôles réussis avec `bash verify.sh` puis exécuter les deux recherches du bloc de démonstration.
3. Pour chaque bridge, contrôler une décrémentation unique malgré le rejeu, une confirmation avec bookingRef, deux annulations 204 et le retour au stock initial.
4. Exécuter les deux scénarios d’idempotence avec `--outage` puis le scénario d’observabilité. Ouvrir une trace de hold et une de rejeu dans Jaeger et comparer les appels partenaires.
5. Vérifier les cinq services avec `docker compose ps`. Conserver les volumes H2. Avant d’ajouter un module, repérer les adresses internes et le port hôte disponible sur la machine de passation.
