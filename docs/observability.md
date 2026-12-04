# Suivre un appel d’un bridge jusqu’au partenaire

Les deux JVM Java 17 utilisent l’agent OpenTelemetry **2.22.0**. Il initialise le SDK, extrait le contexte HTTP entrant, chronomètre les appels HTTP et JDBC pris en charge et exporte les spans en lots. Le code métier accède au tracer de cet agent via l’API Java **1.56.0**. Les bridges envoient les traces directement à **Jaeger 2.16.0** via OTLP/HTTP, le protocole de transport OpenTelemetry encodé en Protobuf. [Version de l’agent et du SDK associé](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/tag/v2.22.0)

```text
Client HTTP avec traceparent
    └─ bridge (span serveur)
         ├─ JDBC vers H2 lors des holds, confirmations et rejeux
         └─ span client du partenaire
              ├─ rail : stub JacORB → IIOP
              └─ air  : WebServiceTemplate → HttpURLConnection → SOAP

Chaque agent ── POST http://jaeger:4318/v1/traces ──► Jaeger ──► mémoire
Navigateur ── http://localhost:16686 ──► interface de recherche Jaeger
```

Le service Compose `jaeger` charge [sa configuration v2](../integration/jaeger.yaml). Le récepteur écoute sur toutes les interfaces du conteneur au port 4318, accessible sur `mobilite-net`. Seul le port de consultation 16686 est publié sur la boucle locale. Le stockage conserve au plus 10 000 traces en mémoire et un redémarrage efface l’historique. Les deux volumes H2 appartiennent aux bridges et conservent le journal métier. [Configuration de référence de Jaeger v2.16.0](https://github.com/jaegertracing/jaeger/blob/v2.16.0/cmd/jaeger/config.yaml)

## Paramètres Compose

| Variable | Valeur | Effet |
|---|---|---|
| OTEL_SERVICE_NAME | rail-bridge ou air-bridge | Service à sélectionner dans Jaeger |
| OTEL_EXPORTER_OTLP_ENDPOINT | http://jaeger:4318 | URL de base, l’agent ajoute /v1/traces |
| OTEL_EXPORTER_OTLP_PROTOCOL | http/protobuf | Transport et encodage |
| OTEL_TRACES_EXPORTER | otlp | Envoi des spans |
| OTEL_METRICS_EXPORTER | none | Export de métriques désactivé |
| OTEL_LOGS_EXPORTER | none | Logs applicatifs sur la console |
| OTEL_TRACES_SAMPLER | always_on | Chaque appel est échantillonné pour la démonstration |
| OTEL_PROPAGATORS | tracecontext,baggage | Propagation des en-têtes W3C |

## Générer et retrouver une trace

Depuis la racine, démarrer la pile avec `docker compose up --build -d`. Une fois les bridges disponibles, ce scénario Bash choisit un traceId W3C, l’injecte à l’entrée du bridge ferroviaire et attend que Jaeger ait reçu la requête.

```bash
id=$(tr -d '-' < /proc/sys/kernel/random/uuid)
curl -fsS -H "traceparent: 00-$id-0123456789abcdef-01" \
  'http://localhost:8082/v1/offers?origin=Casablanca&destination=Rabat&date=2026-11-15'
curl --retry 20 --retry-all-errors --retry-delay 1 -fsS \
  "http://localhost:16686/api/traces/$id" |
  jq -e '.data[0].spans[] | {operationName, traceID, spanID, references}'
docker compose logs rail-bridge | grep "trace_id=$id"
echo "http://localhost:16686/trace/$id"
```

Pour l’aérien, utiliser le port 8083, le trajet Rabat–Paris et les logs de `air-bridge`. L’en-tête porte la version `00`, le traceId (32 chiffres hexadécimaux), le spanId du parent (16 chiffres) et les indicateurs (`01` pour une trace échantillonnée). Une application appelante instrumentée injecte normalement ces valeurs elle-même. Le parent imposé dans cet exemple est extérieur à Jaeger.

## Instrumenter le service d’un membre B ou C

1. Reprendre le téléchargement versionné de l’agent depuis Maven Central et l’option JVM `-javaagent:/app/opentelemetry-javaagent.jar` du [Dockerfile du bridge aérien](../integration/air-bridge/Dockerfile). Placer l’option avant `-jar`. Le build contrôle l’empreinte SHA-256 du JAR et le place dans l’image. Pour changer de version, actualiser également cette empreinte.
2. Rattacher le service au réseau Compose, reprendre `<<: *otel` et définir son propre `OTEL_SERVICE_NAME`. L’agent est l’unique propriétaire du SDK. Seule l’API est nécessaire pour ajouter du code de traçage.
3. Pour les appels REST de la future gateway et de la saga, utiliser un client HTTP [pris en charge par l’agent](https://opentelemetry.io/docs/zero-code/java/agent/supported-libraries/). Le client injecte le contexte courant, le serveur réutilise le traceId et crée son propre span. Pour un transport personnalisé, utiliser les propagateurs du `GlobalOpenTelemetry` pour injecter et extraire le contexte dans les métadonnées du transport. Réserver le baggage aux données explicitement partageables.
4. Pour une opération distante spécifique, reprendre la méthode privée `call` de [RailProvider](../integration/rail-bridge/src/main/java/ma/mobility/railbridge/RailProvider.java) ou [AirSoapClient](../integration/air-bridge/src/main/java/ma/mobility/airbridge/AirSoapClient.java). Elle obtient le tracer via `GlobalOpenTelemetry`, démarre un span `CLIENT` sous le contexte actif et le rend courant pendant l’appel. Le nom et les attributs identifient le protocole, le fournisseur et l’opération. Un événement `exception` enregistre le type d’erreur, le statut passe à `ERROR` et l’exception poursuit son chemin métier. Le scope se ferme et `finally` termine le span. Garder les corps de requête, clés et textes libres du partenaire hors des attributs et événements.
5. Reprendre `logging.pattern.console` des propriétés Spring Boot. Logback lit `trace_id` et `span_id` dans le MDC enrichi par l’agent. Le log « Appel SOAP » ou « Appel CORBA » est émis dans le scope du span manuel. Une ligne de démarrage peut avoir deux champs vides. Les logs se consultent avec `docker compose logs <service>`.

## Vérifier le comportement de bout en bout

Sur une pile de démonstration disponible, exécuter depuis la racine avec Python 3 et Docker Compose.

```bash
bash verify.sh
python3 integration/tests/verify-idempotency.py rail --outage
python3 integration/tests/verify-idempotency.py air --outage
python3 integration/tests/verify-observability.py
```

Le dernier scénario suspend puis reprend Jaeger pour conserver les traces antérieures. Il génère ensuite un contexte distinct par requête, compare les spans aux logs et affiche les identifiants consultables. Il teste la recherche, le hold, la confirmation, l’annulation, le rejeu, le refus de stock et la suspension temporaire de chaque partenaire. Les annulations et reprises sont effectuées dans des blocs de nettoyage.

Les spans manuels mesurent l’appel depuis le bridge. Les partenaires n’exportent aucun span interne. Lors d’un rejeu réussi, le journal lit H2 et répond avant l’entrée dans le client distant. Si Jaeger est indisponible, l’export asynchrone peut perdre des traces. Les routes métier continuent à utiliser les partenaires et le journal.

## Trace de bout en bout : de la gateway aux fournisseurs

Les sept services Java (gateway, deux bridges, carsharing, pricing, booking, notification) portent l'agent et un
`OTEL_SERVICE_NAME` distinct. Une recherche `GET /v1/search` donne une seule trace :

```text
gateway (span serveur GET /v1/search)
   ├─ client HTTP → rail-bridge → span CLIENT CORBA
   ├─ client HTTP → air-bridge  → span CLIENT SOAP
   └─ client HTTP → carsharing-service → JDBC
```

La gateway lance les trois appels en parallèle sur son propre pool de threads ; l'agent copie le contexte vers ces
threads, ce qui garde les trois branches dans la même trace.

Deux scripts, à lancer depuis la racine :

```bash
bash demo/check-tracing-config.sh   # sans Docker : agent, `<<: *otel` et nom unique pour chaque service
bash demo/trace-demo.sh             # pile démarrée : impose un traceId, interroge Jaeger, liste les services de la trace
```

`trace-demo.sh` échoue si l'un des quatre services (gateway, rail-bridge, air-bridge, carsharing-service) manque dans
la trace. Pour l'oral, la page de la trace s'ouvre avec `http://localhost:16686/trace/<traceId>`.

