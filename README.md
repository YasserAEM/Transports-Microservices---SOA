<a id="haut"></a>

<div align="center">

<h1>Plateforme de mobilité multimodale</h1>

<p>
  Réserver un train, un avion et une voiture partagée avec une seule API, en fédérant CORBA, SOAP et microservices REST.<br>
  Projet IAE : architectures distribuées, SOA et microservices (ENSIAS), encadré par le Pr. Mahmoud NASSAR<br><br>
  <a href="docs/phase-b-handover.md"><strong>Explorer la documentation »</strong></a>
</p>

</div>

<details>
  <summary>Sommaire</summary>
  <ol>
    <li><a href="#a-propos">À propos du projet</a>
      <ul>
        <li><a href="#cible">Le cas d'usage</a></li>
        <li><a href="#technologies">Construit avec</a></li>
      </ul>
    </li>
    <li><a href="#demarrage">Démarrage</a></li>
    <li><a href="#utilisation">Utilisation</a></li>
    <li><a href="#arborescence">Arborescence</a></li>
    <li><a href="#avancement">Feuille de route</a></li>
    <li><a href="#limites">Limites</a></li>
    <li><a href="#equipe">Équipe</a></li>
    <li><a href="#remerciements">Remerciements</a></li>
  </ol>
</details>

<a id="a-propos"></a>

## À propos du projet

Un voyageur veut aller de Casablanca à Paris en enchaînant train, avion et voiture. Chaque opérateur a son propre
système : un serveur **CORBA** pour le rail, un service **SOAP** pour l'air, des **microservices REST** pour le reste.
Le projet les fédère derrière une API commune et pose les bases d'une réservation fiable. Il montre comment :

- masquer CORBA et SOAP derrière un modèle canonique et des bridges idempotents ;
- ajouter des microservices (autopartage, tarification, dossiers, notifications), chacun avec sa propre base ;
- faire circuler les événements par un bus (RabbitMQ), sans en perdre ni les traiter deux fois ;
- exposer le tout par une gateway qui authentifie (JWT) et qui répond même si un fournisseur est en panne ;
- suivre une requête de bout en bout avec OpenTelemetry et Jaeger.

Le travail est séquentiel, en trois phases : **A** les bridges, **B** les microservices, le bus et la gateway,
**C** l'orchestrateur de saga (réservation avec compensation).

![Architecture de la phase B](docs/img/phase-b/12-architecture-phase-b.png)

<a id="cible"></a>

### Le cas d'usage

| Élément | Choix |
|---|---|
| Utilisateur | un voyageur qui prépare un trajet multimodal |
| Modes | train (`RAIL`, CORBA), avion (`AIR`, SOAP), voiture partagée (`CAR`, REST) |
| Contrat commun | [Provider v1](docs/api/provider-v1.yaml) : recherche, hold, confirm, cancel |
| Monnaie | dirham marocain, prix en centimes (`priceMinor`) |
| Hold | maintien de 10 minutes, rejouable avec la même clé d'idempotence |
| Trajets d'exemple | Casablanca→Rabat (train et voiture), Casablanca→Paris (avion), le 15 novembre 2026 |
| Réservation multimodale | saga avec compensation : [cycle de réservation](docs/03-semantique-saga.md) et [contrat d'entrée](docs/api/saga-v1.yaml) |

Décisions : [ADR 001 à 006](docs/adr) et [rapport de la phase B](docs/rapport-phase-b.md).

<p align="right">(<a href="#haut">retour en haut</a>)</p>

<a id="technologies"></a>

### Construit avec

![Java](https://img.shields.io/badge/Java_17-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white)
![Spring Boot](https://img.shields.io/badge/Spring_Boot-6DB33F?style=for-the-badge&logo=springboot&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-C71A36?style=for-the-badge&logo=apachemaven&logoColor=white)
![Docker](https://img.shields.io/badge/Docker-2496ED?style=for-the-badge&logo=docker&logoColor=white)
![RabbitMQ](https://img.shields.io/badge/RabbitMQ-FF6600?style=for-the-badge&logo=rabbitmq&logoColor=white)
![JWT](https://img.shields.io/badge/JWT-000000?style=for-the-badge&logo=jsonwebtokens&logoColor=white)
![OpenAPI](https://img.shields.io/badge/OpenAPI-6BA539?style=for-the-badge&logo=openapiinitiative&logoColor=white)
![OpenTelemetry](https://img.shields.io/badge/OpenTelemetry-425CC7?style=for-the-badge&logo=opentelemetry&logoColor=white)
![Jaeger](https://img.shields.io/badge/Jaeger-66CFE3?style=for-the-badge&logo=jaeger&logoColor=black)
![JUnit](https://img.shields.io/badge/JUnit_5-25A162?style=for-the-badge&logo=junit5&logoColor=white)
![CORBA](https://img.shields.io/badge/CORBA-JacORB_3.9-5C5C5C?style=for-the-badge)
![SOAP](https://img.shields.io/badge/SOAP-Spring_WS-5C5C5C?style=for-the-badge)
![H2](https://img.shields.io/badge/H2-2.3-1F4E79?style=for-the-badge)

Aussi : Spring Security (JWT HS256), Spring AMQP, Spring Data JPA et JAXB.

<p align="right">(<a href="#haut">retour en haut</a>)</p>

<a id="demarrage"></a>

## Démarrage

### Prérequis

Docker avec Compose et BuildKit (`ADD --checksum` et montages de cache), un accès à Docker Hub et à Maven Central
en HTTPS. Pour compiler et tester en local : JDK 17, Maven 3.9, Bash, curl et Python 3.

### Installation

```bash
git clone <adresse-du-depot> mobilite
cd mobilite
mvn -version                 # Maven doit utiliser Java 17
mvn -B clean verify          # compile tous les modules et lance les tests
docker compose up --build -d
sleep 90
docker compose ps
bash demo/verify-phase-b.sh
```

`verify-phase-b.sh` doit se terminer par `PHASE B OK`. Les bridges et les serveurs CORBA et SOAP peuvent mettre une
vingtaine de secondes à répondre après le démarrage : le script réessaie la recherche. Détail de la phase A, démonstration
des bridges et dépannage : [phase-a-demarrage.md](docs/phase-a-demarrage.md) et [01-demarrage.md](docs/01-demarrage.md).

<p align="right">(<a href="#haut">retour en haut</a>)</p>

<a id="utilisation"></a>

## Utilisation

Tous les appels passent par la gateway (`http://localhost:8088`), sauf mention contraire.

| Service | Depuis l'hôte | Rôle |
|---|---|---|
| gateway | http://localhost:8088 | JWT, relais, recherche agrégée, entrée des réservations |
| carsharing-service | http://localhost:8084 | Provider v1 pour le mode `CAR` |
| pricing-service | http://localhost:8085 | frais par ligne et remise multimodale de 5 % |
| booking-service | http://localhost:8086 | dossier d'une saga, événements par outbox |
| notification-service | http://localhost:8087 | notifications à partir des événements, sans doublon |
| rail-bridge, air-bridge | http://localhost:8082, http://localhost:8083 | Provider v1 pour le rail et l'air |
| RabbitMQ | http://localhost:15672 | exchange `mobility.events` (utilisateur `mobility`, mot de passe `mobility`) |
| Jaeger | http://localhost:16686 | traces de bout en bout |
| orchestrateur | http://localhost:8089 | saga de réservation : hold, confirm, compensation, reprises, circuit breaker (phase C) |

**Recette complète**

```bash
TOKEN=$(curl -s -X POST localhost:8088/v1/auth/token -H 'Content-Type: application/json' \
  -d '{"username":"demo","password":"demo"}' | sed -n 's/.*"accessToken":"\([^"]*\)".*/\1/p')

# 1. Recherche : rail et voiture sur Casablanca-Rabat, avion sur Casablanca-Paris
curl -s -G localhost:8088/v1/search -H "Authorization: Bearer $TOKEN" \
  --data-urlencode origin=Casablanca --data-urlencode destination=Rabat --data-urlencode date=2026-11-15

# 2. Réservation : relayée à l'orchestrateur (202, la saga s'exécute en arrière-plan)
curl -s -i -X POST localhost:8088/v1/bookings -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: recette-1' \
  -d '{"offerIds":["CAR:V1"],"passengers":[{"firstName":"Ada","lastName":"Lovelace"}]}'

# 3. Événement publié deux fois, une seule notification
bash demo/publish-test-event.sh

# 4. Une trace de bout en bout (gateway, bridges, carsharing)
bash demo/trace-demo.sh
```

| Commande | Rôle |
|---|---|
| `mvn -B clean verify` | compile et teste tous les modules |
| `mvn -B -pl gateway -am verify` | un seul module et ses dépendances (remplacer `gateway`) |
| `docker compose up --build -d` | démarre toute la pile |
| `docker compose ps` | état des services |
| `bash verify.sh` | quatre contrôles des partenaires (phase A) |
| `bash demo/verify-phase-b.sh` | vérification de bout en bout de la phase B (la section 3 attend 502 : relancer avec l'orchestrateur arrêté) |
| `bash demo/verify-phase-c.sh` | recette de la phase C : trois scénarios de saga et événements |
| `bash demo/saga-nominal.sh` | S1 : train, voiture et avion confirmés |
| `bash demo/saga-echec.sh` | S2 : vol complet, voiture annulée |
| `bash demo/saga-echec-force.sh` | S3 : échec forcé après confirmation du train, annulation rejouée |
| `bash demo/gateway-demo.sh` | refus sans jeton, jeton, devis relayé |
| `bash demo/search-demo.sh [origine] [destination] [date]` | recherche multimodale lisible |
| `bash demo/booking-relay-demo.sh` | validation et relais de la réservation |
| `bash demo/publish-test-event.sh` | dédoublonnage des notifications |
| `bash demo/trace-demo.sh` | trace de recherche dans Jaeger |
| `docker compose down -v` | arrête tout et supprime les volumes |

**Phase C.** L'orchestrateur (`orchestrator/`) implémente [`docs/api/saga-v1.yaml`](docs/api/saga-v1.yaml). Rapport : [rapport-phase-c.md](docs/rapport-phase-c.md) ; décisions : [ADR 007](docs/adr/007-orchestration-vs-choregraphie.md) et [ADR 008](docs/adr/008-tracage-et-resilience.md). Le profil Spring `demo` est actif par défaut dans le compose (`ORCHESTRATOR_PROFILES=default` pour le désactiver) ; il autorise l'en-tête `X-Demo-Fail-At`. Le stock de démonstration est petit : `docker compose down -v` le réinitialise. Passation précédente : [phase-b-handover.md](docs/phase-b-handover.md). Chaque service a son README (`services/*/README.md`, `gateway/README.md`, `orchestrator/README.md`).

<p align="right">(<a href="#haut">retour en haut</a>)</p>

<a id="arborescence"></a>

## Arborescence

| Dossier | Contenu |
|---|---|
| `gateway/` | point d'entrée unique : JWT, relais, recherche agrégée, réservation |
| `orchestrator/` | saga de réservation : exécution, compensation, reprises, circuit breaker, événements (phase C) |
| `services/` | carsharing, pricing, booking et notification |
| `integration/canonical-model/` | DTO et interface Java du fournisseur |
| `integration/bridge-idempotency/` | journal des holds et confirmations (JPA, H2) |
| `integration/rail-bridge/`, `integration/air-bridge/` | adaptateurs REST vers CORBA et SOAP |
| `integration/events/`, `integration/rabbitmq/` | format des événements et exchange `mobility.events` |
| `rail-operator-corba/`, `air-partner-soap/` | partenaires fournis, jamais modifiés |
| `demo/`, `verify.sh`, `integration/tests/` | démonstrations et vérifications |
| `docs/` | contrats, ADR, rapport, passations et captures |
| `docker-compose.yml`, `pom.xml` | pile de démonstration et réacteur Maven |

<a id="avancement"></a>

## Feuille de route

- [x] **Phase A** : bridges CORBA et SOAP, modèle canonique, idempotence, traçage
- [x] Autopartage, tarification, dossiers (une base par service)
- [x] RabbitMQ et événements de saga, notifications sans doublon
- [x] Gateway, authentification JWT et recherche agrégée avec résultat partiel
- [x] Contrat d'entrée de la saga et traçage de bout en bout
- [x] Tests, vérification de bout en bout, ADR 004 à 006 et rapport
- [x] **Phase C** : orchestrateur de saga, compensation, reprises bornées et circuit breaker
- [x] ADR 007 et 008, rapport de la phase C, recette `verify-phase-c.sh`
- [ ] Recette finale sur un clone neuf

<a id="limites"></a>

## Limites

- Le compte `demo` / `demo` et le secret JWT de démonstration sont des valeurs de développement (`GATEWAY_AUTH_SECRET`).
- Bases H2 en fichier, une par service : suffisant pour la démonstration, pas pour une charge réelle.
- Aucun trajet de démonstration n'a les trois modes à la fois.
- Les partenaires gardent leur stock en mémoire : un redémarrage peut les désynchroniser de leur journal.
- Un résultat `OUTCOME_UNCERTAIN` d'un bridge, ou un hold resté sans réponse, demande un rapprochement manuel : l'orchestrateur le signale (`FAILED`) mais ne le résout pas.
- L'orchestrateur est une instance unique ; son état est un fichier H2.
- Le stock de démonstration est petit (5 voitures Casablanca-Rabat, 3 places Casablanca-Madrid) : réinitialiser avec `docker compose down -v`.
- Les scripts `saga-*.sh` envoient les offres directement à l'orchestrateur ; par la gateway, la réservation exige que la gateway joigne le champ `offers` (ADR 007).

<a id="equipe"></a>

## Équipe

<a href="https://github.com/atkoussama"><img src="https://github.com/atkoussama.png?size=64" width="48" height="48" alt="Photo GitHub d'Oussama" align="middle"></a>&nbsp; <a href="https://github.com/atkoussama"><strong>Oussama Ait Elkabir</strong></a>

<a href="https://github.com/Akram-Alm"><img src="https://github.com/Akram-Alm.png?size=64" width="48" height="48" alt="Photo GitHub d'Akram" align="middle"></a>&nbsp; <a href="https://github.com/Akram-Alm"><strong>Akram AL OUMAMI</strong></a>

<a href="https://github.com/YasserAEM"><img src="https://github.com/YasserAEM.png?size=64" width="48" height="48" alt="Photo GitHub de Yasser" align="middle"></a>&nbsp; <a href="https://github.com/YasserAEM"><strong>Yasser AIT EL MOUDDEN</strong></a>

<p align="right">(<a href="#haut">retour en haut</a>)</p>

<a id="remerciements"></a>

## Remerciements

- Pr. Mahmoud NASSAR pour l'encadrement et le sujet
- ENSIAS (École Nationale Supérieure d'Informatique et d'Analyse des Systèmes)

<p align="right">(<a href="#haut">retour en haut</a>)</p>
