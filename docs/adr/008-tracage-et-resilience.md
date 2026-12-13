# ADR 008 — Traçage OpenTelemetry et résilience par reprises classées et circuit breaker

**Statut** — Acceptée et mise en œuvre en phases A et C.

## Contexte et problématique

Un parcours de réservation traverse trois protocoles (REST, CORBA, SOAP) et jusqu'à huit services. Sans traçage distribué, une panne y est introuvable. Les ponts peuvent aussi répondre lentement ou pas du tout, et les opérations qui engagent des places ne se rejouent pas à l'aveugle : une politique de reprise générique sur tous les 409 ou tous les 503 risquerait de réserver deux fois.

## Options envisagées

Pour le traçage : instrumenter le code à la main, ou utiliser l'agent Java OpenTelemetry. Pour la résilience : la bibliothèque Resilience4j complète (Retry, TimeLimiter, CircuitBreaker) en annotations ou en décorateurs, ou une politique écrite dans la saga. Plusieurs couches de reprises (gateway, orchestrateur, ponts) étaient aussi possibles.

## Décision retenue

**Traçage.** L'agent OpenTelemetry 2.22.0 est attaché à chaque JVM (variables communes du compose) et exporte vers Jaeger 2.16.0 en OTLP/HTTP. Il instrumente HTTP, JDBC et AMQP sans code ; seuls les appels CORBA et SOAP des ponts reçoivent un span manuel. Les logs portent `trace_id` et `span_id`, et chaque événement de saga porte le `traceId` courant.

**Résilience, une seule couche de reprises, dans l'orchestrateur.** Chaque appel a un délai de connexion de 2 secondes et de lecture de 15 secondes. Une erreur est rejouée, avec la même identité, au plus 3 fois (5 pour une annulation), avec une attente doublée à chaque essai (200 ms, plafond de 2 s), seulement si elle est sûre à rejouer : pas de réponse, journal du pont indisponible, demande identique en cours, circuit ouvert, et `PROVIDER_UNAVAILABLE` pour une annulation. `NOT_AVAILABLE`, `IDEMPOTENCY_CONFLICT` et les autres erreurs de requête ne se rejouent jamais, ni `OUTCOME_UNCERTAIN`. Chaque service distant a un **circuit breaker** Resilience4j (fenêtre de 10 appels, ouverture à 50 % d'échecs après 5 appels, 10 secondes d'ouverture) qui ne compte que les pannes d'infrastructure (réseau, délai, 5xx) : un refus métier ne mesure pas la santé du partenaire. Un circuit ouvert diffère l'appel (`CIRCUIT_OPEN`, jamais parti donc non incertain).

## Justification

L'agent évite d'écrire du code de traçage et suit les protocoles standard ; un span manuel suffit là où l'agent ne voit pas le protocole. Les reprises sont écrites dans le `SagaRunner` plutôt qu'avec le module Retry de Resilience4j parce qu'elles doivent connaître l'opération et le code d'erreur, et être enregistrées dans les étapes de la saga (nombre d'essais, erreur, code). Une seule couche évite de multiplier les essais : trois couches de trois essais feraient neuf appels pour une seule panne. L'identité rejouée (clé d'idempotence) rend le rejeu sans danger pour les ponts, qui renvoient la référence déjà obtenue.

## Conséquences positives et négatives

Une saga se lit comme un parcours dans Jaeger, et un partenaire en panne n'est plus appelé en boucle. En contrepartie, un circuit ouvert pendant une saga fait échouer l'étape après ses essais, puis compense ; l'état du circuit est en mémoire et se réinitialise au redémarrage. Les délais cumulés d'un appel (15 secondes par essai) restent très inférieurs aux 10 minutes de maintien d'un hold.

## Limites

Jaeger conserve les traces en mémoire (10 000 au plus) et les perd au redémarrage. Les seuils du circuit breaker ne sont pas calibrés sur une charge réelle. La gateway n'a ni reprise ni circuit breaker : un service lent y coûte son délai puis une réponse 504. Un résultat `OUTCOME_UNCERTAIN` ou un hold sans réponse demande un rapprochement manuel : l'orchestrateur le signale mais ne le résout pas.
