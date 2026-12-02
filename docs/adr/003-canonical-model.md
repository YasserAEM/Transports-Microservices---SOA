# ADR 003 — Partager Provider v1 et un modèle pivot Java

**Statut** — Acceptée et mise en œuvre en phase A.

## Contexte et problématique

Les trajets ferroviaires et les vols ont des identifiants et des représentations propres. La recherche multimodale et la saga doivent pouvoir manipuler une offre et adresser le bon fournisseur sans décoder son protocole.

## Options envisagées

Publier uniquement OpenAPI laisserait chaque équipe générer ou écrire ses propres types. Cela facilite la diversité des langages, mais chaque consommateur Java devrait gérer la correspondance entre les mêmes champs. Un petit module Java partagé complète le contrat HTTP.

## Décision retenue

Le fichier `docs/api/provider-v1.yaml` décrit l’API versionnée sous `/v1`. Le module `canonical-model` fournit les DTO Java, les modes et l’interface `MobilityProvider` (search, hold, confirm, cancel). Le contrôleur ajoute les en-têtes HTTP et enveloppe les références dans les DTO de réponse.

L’offerId associe le préfixe `RAIL:` ou `AIR:` à la référence native, également exposée dans `providerRef`. Les références de maintien et de réservation restent opaques. Le prix entier est exprimé en centimes de MAD. La date de recherche est calendaire. Les horodatages renvoyés incluent un décalage UTC. Le rail interprète les heures locales dans `Africa/Casablanca`. L’air conserve un décalage fourni et applique le même fuseau en son absence. Une arrivée absente ou vide devient nulle.

## Justification

Un même DTO permet de lire les deux réponses et de comparer les prix sans arrondi. Les consommateurs peuvent aiguiller une demande par fournisseur et traiter les erreurs selon le statut HTTP et le champ `code` de `ErrorResponse`.

## Conséquences positives et négatives

Chaque service embarque le JAR dans son exécutable et possède son propre état à l’exécution. Le partage réduit la duplication Java et crée une dépendance de compilation. Une évolution des DTO demande de vérifier les consommateurs et leur compatibilité avec OpenAPI.

## Limites

La bibliothèque ne valide pas à elle seule le contrat HTTP ni l’idempotence. Un offset déduit de Casablanca reste une hypothèse, y compris pour une arrivée internationale. Le contrat accepte le mode CAR, dont le service relève d’une phase ultérieure.
