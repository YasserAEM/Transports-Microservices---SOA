# ADR 007 — Orchestration plutôt que chorégraphie pour la saga de réservation

**Statut** — Acceptée et mise en œuvre en phase C.

## Contexte et problématique

Une réservation multimodale engage trois opérateurs (rail, avion, autopartage) et doit finir **entièrement confirmée ou entièrement annulée**. Aucun opérateur ne partage de transaction avec les autres : chacun est cohérent en interne, la cohérence d'ensemble n'existe qu'à la fin de la saga. Il faut décider qui conduit la suite des étapes et qui déclenche les annulations quand l'une d'elles échoue.

## Options envisagées

Dans une **chorégraphie**, chaque service réagit aux événements des autres : le service qui réussit publie un événement, le suivant le consomme et agit, et un échec déclenche des événements de compensation que les services précédents écoutent. Aucun composant central ne connaît le déroulement complet. Dans une **orchestration**, un composant unique appelle les services dans l'ordre, enregistre l'état de la saga et déclenche lui-même les annulations.

## Décision retenue

Un orchestrateur Spring Boot (`orchestrator`, port 8089). Il persiste chaque saga (`saga_instance`) et chacune de ses étapes (`saga_step`, écrite `STARTED` avant l'appel et `DONE` avec la référence reçue juste après). Il appelle les opérateurs en REST synchrone avec des clés d'idempotence stables (`sagaId:HOLD:offre`), dans l'ordre devis, holds, confirms, puis création du dossier. En cas d'échec définitif, il passe en mode compensation (enregistré en base) et annule en ordre inverse, par `bookingRef` pour une réservation confirmée et par `holdId` sinon, puis crée un dossier `CANCELLED`. Les événements `SagaStarted`, `StepCompleted` et `StepFailed` sont publiés sur RabbitMQ par le patron outbox, pour l'audit et les notifications : le bus ne pilote pas la saga.

## Justification

Les opérateurs ne publient aucun événement : ils sont derrière des bridges synchrones (CORBA et SOAP convertis en REST). Une chorégraphie obligerait chaque bridge à écouter le bus et à décider de ses propres compensations, ce qui disperserait l'ordre des étapes et la logique d'annulation dans quatre services. L'orchestration garde ces règles en un seul endroit, lisible dans une table d'étapes, testable sans bus, et visible comme un seul parcours dans Jaeger. Elle permet aussi de reprendre une saga interrompue exactement là où elle s'est arrêtée.

## Conséquences positives et négatives

L'état d'une réservation se lit directement (`GET /v1/sagas/{id}`) et les cas d'échec (refus, panne, plantage pendant la compensation) se testent un par un : 41 tests couvrent l'orchestrateur. En contrepartie, l'orchestrateur est un composant central : s'il est arrêté, aucune saga n'avance, même si son état persistant permet de reprendre au redémarrage (immédiatement, puis toutes les 30 secondes pour une compensation en attente). Il connaît l'adresse de chaque service, ce qui crée un couplage que la chorégraphie évite. La création du dossier `CONFIRMED` est la dernière étape : si elle échoue définitivement après les confirmations, la saga compense tout, parce qu'aucun point de non-retour n'a été franchi avant.

## Limites

Une seule instance de l'orchestrateur est prévue : l'exclusion mutuelle entre deux exécutions de la même saga est en mémoire, et deux instances demanderaient un verrou partagé en base. Un hold dont le résultat est incertain (partenaire sans réponse) ne peut pas être annulé faute de référence : la saga finit `FAILED` avec la mention d'un rapprochement manuel avec l'opérateur. La base est un fichier H2, adaptée à la démonstration. Via la gateway, la réservation suppose que la gateway joigne les offres de la recherche (champ `offers`) à la demande, le client ne fournissant jamais de prix.
