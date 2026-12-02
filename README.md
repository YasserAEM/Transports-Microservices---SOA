# Plateforme de mobilité multimodale — phase A

Projet de fin de cycle ingénieur en architectures distribuées (SOA, microservices, CORBA), encadré par le Pr. Mahmoud NASSAR.

La phase A permet de rechercher, maintenir, confirmer et annuler une place de train ou d’avion avec la même API REST. Deux bridges adaptent les contrats des partenaires fournis. Toute adaptation se fait hors des deux répertoires legacy. L’autopartage, la gateway et la saga relèvent des phases suivantes. [Contrat OpenAPI Provider v1](docs/api/provider-v1.yaml) · [Passation aux membres B et C](docs/phase-a-handover.md)

```mermaid
flowchart LR
    Client -->|REST| R[rail-bridge]
    Client -->|REST| A[air-bridge]
    R -->|IOR puis IIOP| Train[Opérateur ferroviaire]
    A -->|SOAP| Avion[Partenaire aérien]
    R --> HR[(Journal H2 rail)]
    A --> HA[(Journal H2 air)]
    R -->|OTLP HTTP| J[Jaeger]
    A -->|OTLP HTTP| J
```

## Structure et versions

| Emplacement | Rôle |
|---|---|
| `pom.xml` | Réacteur Maven, Java 17, parent Spring Boot 3.5.16 |
| `integration/canonical-model/` | DTO et interface Java du fournisseur |
| `integration/bridge-idempotency/` | Journal des holds et confirmations, Spring Data JPA et H2 embarquée 2.3.232 |
| `integration/rail-bridge/` | Adaptateur REST, JacORB 3.9, copie de l’IDL |
| `integration/air-bridge/` | Adaptateur REST, Spring WS et JAXB, XJC via jaxb2-maven-plugin 3.1.0 |
| `rail-operator-corba/`, `air-partner-soap/` | Projets Maven autonomes fournis, dont le partenaire SOAP sous Spring Boot 3.2.5 |
| `ior/` | Fichier RailBooking.ior publié au démarrage par le serveur |
| `docker-compose.yml`, `integration/jaeger.yaml` | Pile de démonstration, Jaeger 2.16.0, agent Java OpenTelemetry 2.22.0 et API 1.56.0 dans les bridges |
| `verify.sh`, `integration/tests/` | Contrôles des partenaires, de l’idempotence et du traçage |
| `docs/` | Contrats, décisions, exploitation et passation |

## Démarrer depuis un clone neuf

Depuis la racine du clone, utiliser Docker avec Compose et BuildKit prenant en charge `ADD --checksum` et les montages de cache. Le démon Docker doit pouvoir tirer les images de Docker Hub et joindre Maven Central en HTTPS. Pour les validations locales, prévoir un JDK 17, Maven 3.9, Bash, curl, jq et Python 3.

```bash
mvn -version                    # vérifier que Maven utilise Java 17
mvn clean verify                # compile les quatre modules et exécute les tests
docker compose config --quiet
docker compose up --build -d
docker compose ps
bash verify.sh
```

Les applications Java peuvent encore démarrer lorsque Compose rend la main. En cas d’échec initial, consulter `docker compose logs rail air rail-bridge air-bridge`, attendre la publication du WSDL et de l’IOR, puis relancer `bash verify.sh`. Ce script contrôle quatre points techniques. Les recherches ci-dessous vérifient ensuite le chemin métier. Pour compiler seulement un bridge et ses dépendances, utiliser par exemple `mvn -pl integration/rail-bridge -am package`. [Démarrage et dépannage](docs/01-demarrage.md)

### Accès aux services

| Service | Depuis l’hôte | Depuis un conteneur sur mobilite-net |
|---|---|---|
| rail | port TCP 1050, fichier `ior/RailBooking.ior` | `rail:1050` (IIOP) |
| air | http://localhost:8081/ws/air.wsdl | `http://air:8080/ws` |
| rail-bridge | http://localhost:8082/v1/offers | `http://rail-bridge:8080/v1` |
| air-bridge | http://localhost:8083/v1/offers | `http://air-bridge:8080/v1` |
| jaeger | http://localhost:16686 | `http://jaeger:16686` (interface), `http://jaeger:4318` (OTLP interne) |

Le rail annonce le nom Docker `rail` dans l’IOR. Un client CORBA utilise les stubs de l’IDL, puis `orb.string_to_object` et `RailBookingHelper.narrow`. Le partenaire aérien publie le WSDL à partir du XSD. Les exemples REST fonctionnent directement depuis l’hôte. [Contrats IDL et SOAP et jeu de données](docs/02-contrats.md)

## Démonstration de passation en Bash

Le jeu de données est figé. Le trajet d’exemple enchaîne Casablanca–Rabat en train et Rabat–Paris en avion le **15 novembre 2026**. Le vol Casablanca–Madrid dispose initialement de trois places pour les essais de refus métier.

Après le démarrage ci-dessus, exécuter le bloc suivant sur la pile de démonstration sans réservation concurrente. Il choisit une offre disponible, maintient une place, rejoue le hold avec la même clé, confirme et annule deux fois. Il compare le stock avant et après pour chaque bridge.

```bash
demo() (
  set -euo pipefail
  base="http://localhost:$1/v1"
  origin=$2
  destination=$3
  search() {
    curl -fsSG "$base/offers" --data-urlencode "origin=$origin" \
      --data-urlencode "destination=$destination" --data-urlencode date=2026-11-15
  }
  offers=$(search)
  echo "$offers" | jq .
  offer=$(jq -er 'first(.[] | select(.available > 0)) | .offerId' <<<"$offers")
  stock() { jq -er --arg id "$offer" '.[] | select(.offerId == $id) | .available'; }
  initial=$(stock <<<"$offers")
  key=$(python3 -c 'import uuid; print(uuid.uuid4())')
  body=$(jq -nc --arg id "$offer" '{offerId:$id,quantity:1}')
  hold() {
    curl -fsS "$base/holds" -H "Idempotency-Key: $key" \
      -H 'Content-Type: application/json' --data "$body" | jq -er .holdId
  }
  cancel() {
    curl -fsS -o /dev/null -w '%{http_code}' -X POST "$base/bookings/$ref/cancel"
  }
  ref=$(hold)
  trap 'if [[ -n "$ref" ]]; then cancel; fi' EXIT
  echo "Maintien $ref"
  test "$(hold)" = "$ref"
  test "$(search | stock)" -eq "$((initial - 1))"
  booking=$(curl -fsS -X POST "$base/holds/$ref/confirm" | jq -er .bookingRef)
  ref=$booking
  echo "Réservation $booking"
  test "$(cancel)" = 204
  test "$(cancel)" = 204
  test "$(search | stock)" -eq "$initial"
  ref=
  echo "Stock restitué à $initial"
)
(set -e; demo 8082 Casablanca Rabat; demo 8083 Rabat Paris)
```

Ouvrir Jaeger, sélectionner `rail-bridge` ou `air-bridge`, cliquer sur **Find Traces** et ouvrir une requête. Le premier hold contient un span client `corba.hold` ou `soap.holdFlight`. Le rejeu consulte H2 et évite un second appel partenaire. [Retrouver une trace précise et ses logs](docs/observability.md)

### Validation approfondie

```bash
python3 integration/tests/verify-idempotency.py rail --outage
python3 integration/tests/verify-idempotency.py air --outage
python3 integration/tests/verify-observability.py
docker compose ps
```

Exécuter ces scénarios successivement. Ils recréent les bridges avec leurs volumes, testent les appels concurrents, suspendent temporairement des conteneurs et annulent les réservations d’essai. Une confirmation d’essai volontairement incertaine reste inscrite dans chaque journal.

## Reproductibilité et limites

- Compose construit les partenaires depuis leurs répertoires et les bridges depuis la racine. Les Dockerfiles des bridges copient les POM nécessaires au réacteur et les sources locales. Les stubs CORBA et JAXB sont générés au build.
- Les bridges utilisent un cache BuildKit Maven partagé et verrouillé. Il peut démarrer vide. Aucun montage du `~/.m2` de l’hôte ni copie préalable de JAR n’est prévu. Les partenaires tentent un préchargement Maven, puis leur étape `package` doit réussir. L’agent provient de Maven Central avec version et SHA-256 fixés. En cas d’interruption, vérifier DNS, proxy et accès HTTPS du **builder**, puis relancer le build. Les tags des images de base peuvent évoluer et les téléchargements exigent un réseau fonctionnel à froid.
- Chaque bridge dispose d’un volume H2 indépendant. Conserver ces volumes pour retrouver les résultats après recréation. Les partenaires gardent leur stock et leurs réservations en mémoire. Un redémarrage partenaire peut donc désynchroniser son état du journal. Jaeger stocke également ses traces en mémoire.
- Un hold expire après dix minutes. Rejouer sa clé retourne son résultat historique. Une panne entre mutation distante et écriture locale peut imposer une réconciliation. [Cycle de réservation](docs/03-semantique-saga.md) · [Conduite à tenir pour la saga](docs/phase-a-handover.md)
- Les heures sans décalage sont interprétées dans le fuseau de Casablanca. La classification des refus SOAP dépend des libellés du partenaire. [ADR CORBA](docs/adr/001-bridge-corba.md) · [ADR SOAP](docs/adr/002-bridge-soap.md) · [ADR modèle canonique](docs/adr/003-canonical-model.md)
