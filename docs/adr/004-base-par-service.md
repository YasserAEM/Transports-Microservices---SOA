# ADR 004 — Une base de données par microservice

**Statut** — Acceptée et mise en œuvre en phase B.

## Contexte et problématique

La phase B ajoute quatre services qui gardent un état : carsharing (véhicules et maintiens), pricing (historique des devis), booking (dossiers de voyage) et notification (notifications envoyées). Les deux bridges de la phase A ont déjà un journal d'idempotence. Il faut décider si ces services partagent une base ou si chacun a la sienne.

## Options envisagées

Une base commune éviterait de multiplier les fichiers et permettrait des jointures, par exemple entre un dossier et ses notifications. En contrepartie, les services seraient liés par le schéma : modifier une table obligerait à coordonner plusieurs équipes, et une transaction locale pourrait cacher une dépendance qui ne survivrait pas à la séparation des déploiements. Une base par service coûte plus de configuration mais garde chaque service propriétaire de ses données.

## Décision retenue

Chaque service a sa propre base H2 en mode fichier, dans un volume Docker distinct : `/data/carsharing`, `/data/pricing`, `/data/booking`, `/data/notification`, et `/data/rail` et `/data/air` pour les journaux des bridges. Aucun service ne connaît l'URL, le schéma ou les identifiants d'une autre base. Les données qui doivent circuler passent par une API REST (le dossier garde le `holdId` et le `bookingRef` comme simples chaînes, sans clé étrangère) ou par un événement RabbitMQ.

## Justification

Le sujet demande des microservices indépendants : un service doit pouvoir être reconstruit, redémarré ou remplacé sans toucher aux autres. Avec une base par service, le redémarrage d'un service n'affecte pas les autres, et un volume perdu n'efface que les données de ce service. Les règles d'intégrité (la contrainte unique sur `saga_id` du booking, sur `event_id` de la notification) restent locales et suffisent à rendre ces services idempotents.

## Conséquences positives et négatives

Les services peuvent évoluer séparément, et leurs tests n'ont besoin d'aucun autre service. La cohérence entre services n'est plus garantie par une transaction : elle repose sur la saga (compensation), sur l'idempotence et sur les événements, donc sur une cohérence à terme. Aucune requête ne peut joindre deux services : une vue qui combine un dossier et ses notifications se compose dans le client ou dans la gateway.

## Limites

H2 en fichier convient à la démonstration, pas à la production : pas de réplication ni de haute disponibilité. Un déploiement réel utiliserait un SGBD serveur par service, par exemple PostgreSQL, sans changer la logique. Plusieurs fichiers H2 distincts ne prouvent pas, à eux seuls, l'indépendance : elle tient à l'absence de dépendance de schéma et de connexion entre services, que la relecture du code et du compose permet de contrôler.
