# ADR 002 — Adapter les messages SOAP du partenaire aérien

**Statut** — Acceptée et mise en œuvre en phase A.

## Contexte et problématique

Le partenaire aérien non modifiable publie un WSDL et un XSD. Ses quatre opérations manipulent des messages XML. Les consommateurs de Provider v1 attendent des objets JSON et des erreurs homogènes.

## Options envisagées

Un ESB pourrait centraliser routage et transformations XML. Pour ce partenaire unique, cela ajouterait un moteur de médiation à déployer et à configurer. Un adaptateur Spring dédié concentre la traduction dans le même module que ses tests.

## Décision retenue

Le dépôt conserve une copie du WSDL et du XSD. XJC génère localement les classes JAXB depuis le XSD pendant le build. Spring Web Services envoie les messages au moyen de `WebServiceTemplate` et de `Jaxb2Marshaller`. Compose fixe l’adresse SOAP à `http://air:8080/ws`. Le provider transforme chaque `Flight` en offre canonique, préfixe le flightId par `AIR:` et traduit la quantité en places demandées.

## Justification

Le schéma suffit pour construire les corps de requête et lire les réponses. Le build s’effectue même lorsque le service SOAP est arrêté. La configuration de l’URL permet d’utiliser la même image sur le réseau Compose.

## Conséquences positives et négatives

L’orchestrateur peut utiliser le même client REST que pour le rail. L’équipe du bridge doit en contrepartie maintenir les copies des contrats et vérifier le mapping à chaque évolution du partenaire.

## Limites

Le WSDL ne déclare aucun fault métier typé. Pour hold et confirm, le client reconnaît les préfixes de messages connus (stock insuffisant, vol inconnu, maintien inconnu ou expiré). Ces refus donnent `NOT_AVAILABLE`. Un texte différent ou une réponse illisible laisse l’issue de la mutation incertaine. Un délai réseau ne permet pas de déduire que le partenaire a annulé l’opération.
