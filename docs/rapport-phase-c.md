# Rapport, phase C : saga de réservation, résilience et finalisation

Cette partie du rapport décrit l'orchestrateur de saga, qui transforme les briques des phases A et B en une réservation multimodale **tout ou rien** : le train, l'avion et la voiture sont tous confirmés, ou tous annulés. Le contrat d'entrée est [`docs/api/saga-v1.yaml`](api/saga-v1.yaml) ; les décisions sont justifiées dans les ADR [007](adr/007-orchestration-vs-choregraphie.md) et [008](adr/008-tracage-et-resilience.md).

![Architecture de la plateforme](img/phase-c/13-architecture-phase-c.png)

## 1. La saga de réservation

### Pourquoi une saga

Aucune transaction ne couvre les trois opérateurs : chacun est cohérent en interne (ACID), mais la cohérence d'ensemble n'existe qu'à la fin. Une saga découpe la réservation en transactions locales, chacune avec une action de compensation, et c'est l'orchestrateur qui les enchaîne. Nous avons choisi l'**orchestration** plutôt que la chorégraphie (ADR 007) : les opérateurs sont derrière des bridges synchrones et ne publient aucun événement, et l'ordre des étapes comme la logique d'annulation restent ainsi en un seul endroit.

### Les étapes

Pour une demande portant sur des offres de rail, d'avion et d'autopartage, l'orchestrateur exécute :

| # | Étape | Appel | Compensation |
|---|---|---|---|
| 1 | Devis | pricing-service | aucune |
| 2 à 4 | Hold de chaque offre | pont du mode, avec une clé stable `sagaId:HOLD:offre` | annulation par `holdId` |
| 5 à 7 | Confirm de chaque hold | pont du mode | annulation par `bookingRef` |
| 8 | Dossier `CONFIRMED` | booking-service | aucune : dernière étape |

Un siège est réservé par passager pour le train et l'avion, un véhicule pour l'autopartage. Le client ne fournit jamais de prix : la gateway joint les offres de la recherche (champ `offers`), et l'orchestrateur lit les prix dans ces offres.

![Séquence nominale](img/phase-c/14-sequence-nominal.png)

### Idempotence et reprise après plantage

Chaque saga et chaque étape sont **écrites en base avant l'appel distant** (`STARTED`), puis complétées avec la référence reçue (`DONE` : holdId, bookingRef, dossierId). La clé d'idempotence d'une étape ne change jamais : rejouer un hold renvoie le hold déjà obtenu, rejouer un confirm renvoie le même `bookingRef`. Au démarrage, l'orchestrateur reprend toute saga restée `PENDING` : les étapes `DONE` ne sont pas refaites, la saga repart de la première étape inachevée. `POST /v1/sagas` est lui-même idempotent : la clé `Idempotency-Key` est unique en base, ce qui garantit une seule saga même si deux requêtes identiques arrivent en même temps (un test lance huit requêtes parallèles).

## 2. La compensation

Quand une étape échoue pour de bon, la saga entre en **mode compensation**, enregistré en base : même un redémarrage au milieu des annulations ne la perd pas. Les offres sont parcourues en ordre inverse ; pour chacune, on annule par `bookingRef` si le confirm avait réussi, sinon par `holdId`. L'annulation est une opération idempotente : l'annuler deux fois ne produit aucune erreur, ce que le script `demo/saga-echec-force.sh` démontre en rejouant l'annulation du train. On crée ensuite un dossier `CANCELLED`, ce qui fait publier `BookingCompensated` par le booking-service.

![Séquence de compensation](img/phase-c/15-sequence-compensation.png)

Une saga se termine dans l'un de ces états :

| État | Signification |
|---|---|
| `CONFIRMED` | tout est confirmé, dossier créé |
| `COMPENSATED` | tout ce qui avait été réservé est annulé |
| `FAILED` | rien n'avait été réservé, **ou** une intervention est nécessaire (hold sans réponse, annulation refusée) |

Le cas délicat est le **hold dont on ignore l'issue** : si un partenaire ne répond pas, il a pu appliquer l'opération sans que nous ayons la référence pour l'annuler. L'orchestrateur compense tout le reste, puis termine en `FAILED` avec la mention d'un rapprochement manuel : il préfère signaler que supposer.

### Vérification

Trois scénarios rejouables, regroupés par `bash demo/verify-phase-c.sh` :

| Scénario | Script | Résultat attendu |
|---|---|---|
| S1 nominal | `demo/saga-nominal.sh` | `CONFIRMED`, dossier créé |
| S2 échec naturel | `demo/saga-echec.sh` | le vol Casablanca-Madrid n'a que 3 places : on en demande 4 après avoir réservé une voiture ; la voiture est annulée, `COMPENSATED` |
| S3 échec forcé | `demo/saga-echec-force.sh` | `X-Demo-Fail-At: CONFIRM_AIR` : le train déjà confirmé, la voiture et le vol sont annulés, annulation rejouée sans erreur |

L'échec forcé est produit par notre orchestrateur (profil Spring `demo`), jamais par un système partenaire, qui reste inchangé. `mvn -B clean verify` exécute 41 tests pour l'orchestrateur, dont la reprise après plantage, la compensation en ordre inverse, les reprises sur panne transitoire et le circuit breaker contre un vrai serveur HTTP local.

![Recette de la phase C](img/phase-c/16-verify-phase-c.png)

## 3. Observabilité et résilience

### Traçage

Tous les services, orchestrateur compris, portent l'agent OpenTelemetry et envoient leurs traces à Jaeger ; les logs affichent `trace_id` et `span_id`, et chaque événement de saga porte le `traceId` courant. Le parcours d'une réservation se retrouve ainsi comme une seule suite d'appels, à travers REST, CORBA et SOAP.

![Une saga dans Jaeger](img/phase-c/17-jaeger-saga.png)

### Reprises classées, une seule couche

Les reprises sont écrites dans l'orchestrateur et **classées par type d'erreur** (ADR 008). On rejoue, avec la même identité, un appel resté sans réponse, un journal de pont momentanément indisponible, une demande identique encore en cours ou un circuit ouvert, au plus 3 fois (5 pour une annulation), avec une attente qui double (200 ms, plafond 2 s). On ne rejoue jamais un refus métier (`NOT_AVAILABLE`), un conflit de clé ni un résultat incertain : rejouer à l'aveugle risquerait d'engager des places en double. Une seule couche de reprises évite de multiplier les essais. Si un partenaire reste indisponible pendant une compensation, la saga reste en attente et est reprise toutes les 30 secondes.

### Circuit breaker

Chaque service distant a un circuit breaker Resilience4j. Il ne compte que les pannes d'infrastructure (réseau, délai, erreurs 5xx) : un refus métier ne dit rien de la santé du partenaire. Ouvert, il évite d'appeler en boucle un partenaire en panne et renvoie `CIRCUIT_OPEN` sans rien envoyer, donc sans incertitude sur l'état du partenaire.

![Panne du pont aérien](img/phase-c/18-panne-air-bridge.png)

## 4. Limites assumées et conclusion

- L'orchestrateur est une instance unique ; plusieurs instances demanderaient un verrou partagé.
- Un hold sans réponse ou un résultat `OUTCOME_UNCERTAIN` est signalé mais pas résolu : le rapprochement avec l'opérateur est manuel.
- Les bases sont des fichiers H2 et le stock de démonstration est petit (5 voitures Casablanca-Rabat, 3 places Casablanca-Madrid) : `docker compose down -v` le réinitialise.
- La gateway n'a ni reprise ni circuit breaker ; elle répond `504` quand un service est trop lent.
- Les seuils des reprises et du circuit breaker n'ont pas été calibrés sur une charge réelle.

La phase C ferme la boucle ouverte par les deux premières : les bridges isolent CORBA et SOAP, les microservices portent le métier, et l'orchestrateur garantit un résultat cohérent même quand une étape échoue, qu'un partenaire est lent ou que le service lui-même redémarre. Le compromis principal est un composant central de plus, accepté parce que son état est enregistré en base et qu'il peut reprendre là où il s'est arrêté.
