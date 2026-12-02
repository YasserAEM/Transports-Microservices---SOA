# ADR 001 — Exposer l’opérateur ferroviaire par un bridge REST

**Statut** — Acceptée et mise en œuvre en phase A.

## Contexte et problématique

L’opérateur non modifiable publie une interface IDL et une référence d’objet dans un fichier IOR. Le consommateur doit pouvoir chercher et réserver des places sans connaître le cycle de vie d’un ORB.

## Options envisagées

Une intégration directe dans l’orchestrateur économiserait un appel HTTP. Elle y introduirait JacORB, les types IDL, la lecture du fichier partagé et la gestion des exceptions CORBA. Un bridge dédié porte ces dépendances dans un processus distinct.

## Décision retenue

Le module rail-bridge compile sa copie de l’IDL avec JacORB 3.9 pendant la phase Maven `generate-sources`. Le compilateur tourne dans une JVM séparée et écrit les stubs sous `target/`. À chaque opération, le client lit l’IOR monté en lecture seule, appelle `orb.string_to_object`, puis `RailBookingHelper.narrow`. Le stub communique en IIOP avec l’adresse annoncée par le serveur (`rail:1050` sous Compose).

## Justification

La couche anti-corruption traduit un `Trip` en `Offer` et retire le préfixe `RAIL:` pour appeler hold. Elle conserve les références de maintien et de réservation du partenaire. Le contrôleur et le journal distinguent le refus IDL `NotAvailable` (409) d’une indisponibilité technique sur search/cancel (503) et d’une issue incertaine sur hold/confirm (503).

## Conséquences positives et négatives

Les consommateurs peuvent utiliser Provider v1 sans stubs. La relecture de l’IOR permet de suivre son remplacement. En contrepartie, le déploiement comporte un service et un appel réseau supplémentaires. Le bridge doit voir le même fichier que le serveur et résoudre le nom annoncé.

## Limites

Le fichier seul ne prouve pas que l’objet est joignable. Un dépassement du délai de réponse peut masquer une mutation déjà exécutée. Le journal local et le serveur CORBA ne partagent aucune transaction.
