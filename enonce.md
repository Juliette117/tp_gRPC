# TP — Microservices gRPC avec Spring Boot

**Durée indicative :** 6 h · **Niveau :** M1/M2

---

## 1. Contexte

Une boutique en ligne repose sur trois microservices Spring Boot qui communiquent exclusivement en gRPC. Les contrats d'interface (fichiers `.proto`) sont centralisés dans un projet dédié, compilé une fois, puis utilisé comme dépendance par les trois applications.

```
                    ┌──────────────┐
                    │  shop-proto  │  contrats .proto compilés
                    └──────┬───────┘
          ┌────────────────┼────────────────┐
          ▼                ▼                ▼
   ┌─────────────┐  ┌─────────────┐  ┌─────────────┐
   │   catalog   │  │  inventory  │  │    order    │
   │    :9091    │  │    :9092    │  │    :9093    │
   └──────▲──────┘  └──────▲──────┘  └──────┬──────┘
          └────────────────┴────── appels gRPC
```

## 2. Objectifs

- Concevoir des contrats Protobuf et les partager entre plusieurs applications.
- Exposer et consommer des services gRPC avec Spring Boot.
- Mettre en œuvre les quatre types d'appel : unary, server streaming, client streaming, bidirectional streaming.
- Gérer les erreurs avec les codes de statut gRPC, y compris entre services.
- Maîtriser le comportement d'un service quand une dépendance est lente ou indisponible.

## 3. Prérequis

- JDK 21, Maven 3.9+, un IDE Java.
- `grpcurl` pour tester les services en ligne de commande.
- Accès à Maven Central.
- Spring Boot 4.2 (support gRPC natif).

---

## 4. Projet `shop-proto`

Projet Maven indépendant qui contient tous les contrats `.proto` des trois services et produit, par `mvn install`, un jar utilisable comme dépendance.

Exigences :

- Un fichier `.proto` par domaine (catalog, inventory, order), plus un fichier pour les types partagés.
- Contrats versionnés (`v1`) dans leur package.
- Montants monétaires sans nombre à virgule flottante.
- Toute modification d'un contrat doit pouvoir être republiée sans toucher au code des services.

La conception des messages est libre ; elle doit permettre de réaliser toutes les fonctionnalités décrites ci-dessous.

---

## 5. `catalog-service` — port 9091

Référentiel des produits. Un produit a une référence (SKU), un nom, une description, une catégorie (livre, électronique, vêtement) et un prix.

Données initiales :

| SKU | Nom | Catégorie | Prix |
|---|---|---|---|
| BOOK-001 | Clean Architecture | Livre | 32,90 € |
| BOOK-002 | Designing Data-Intensive Applications | Livre | 45,90 € |
| ELEC-001 | Clavier mécanique | Électronique | 89,90 € |
| ELEC-002 | Souris sans fil | Électronique | 29,90 € |
| CLOT-001 | Sweat gRPC | Vêtement | 39,00 € |

Fonctionnalités :

| Fonctionnalité | Type d'appel | Comportement attendu |
|---|---|---|
| Consulter un produit | unary | Renvoie le produit ; erreur `NOT_FOUND` si inconnu, `INVALID_ARGUMENT` si la référence est vide |
| Lister les produits | server streaming | Les produits sont envoyés un par un ; filtrage optionnel par catégorie |

Exigence transverse : chaque appel reçu est tracé dans les logs (méthode, code de retour, durée), sans modifier le code des méthodes métier.

---

## 6. `inventory-service` — port 9092

Gestion des quantités en stock.

Stock initial :

| SKU | Quantité |
|---|---|
| BOOK-001 | 10 |
| BOOK-002 | 3 |
| ELEC-001 | 5 |
| ELEC-002 | 0 |
| CLOT-001 | 20 |

Fonctionnalités :

| Fonctionnalité | Type d'appel | Comportement attendu |
|---|---|---|
| Consulter le stock | unary | Renvoie la quantité disponible ; 0 pour une référence inconnue |
| Réserver | unary | Décrémente le stock et renvoie un identifiant de réservation et la quantité restante ; `FAILED_PRECONDITION` si stock insuffisant, `INVALID_ARGUMENT` si la demande est incohérente |
| Réapprovisionner | client streaming | Le client envoie une série de lignes (référence, quantité) ; à la fin, le service renvoie un récapitulatif : nombre de lignes, total d'unités, niveau final de chaque référence concernée |

Exigence : deux réservations simultanées ne doivent jamais produire un stock négatif.

---

## 7. `order-service` — port 9093

Prise de commandes. Ce service est à la fois serveur gRPC et client des deux autres services.

Une commande contient un client et une ou plusieurs lignes (référence, quantité). Une commande créée comporte un identifiant, le détail des lignes (nom du produit, prix unitaire, total de la ligne, identifiant de réservation), le total général, un statut et une date de création.

Fonctionnalités :

| Fonctionnalité | Type d'appel | Comportement attendu |
|---|---|---|
| Créer une commande | unary | Vérifie les produits auprès du catalogue, réserve le stock, calcule les montants |
| Consulter une commande | unary | `NOT_FOUND` si inconnue |
| Passer des commandes en lot | bidirectional streaming | Chaque commande reçue produit immédiatement un résultat (commande créée ou erreur) ; une commande en échec n'interrompt pas le flux |

Règles :

- Une commande dont **une** ligne ne peut pas être servie ne doit réserver **aucune** ligne.
- Une erreur provenant d'un autre service est renvoyée au client avec son code d'origine et l'indication du service en cause.
- Un appel vers un autre service ne doit jamais attendre plus de 2 secondes ; ce délai est configurable.
- Les adresses des autres services sont configurables.

---

## 8. Tests

### 8.1 Tests automatisés

Chaque service dispose de tests d'intégration couvrant ses cas nominaux et ses cas d'erreur, exécutables par `mvn verify` **sans démarrer les autres services** et sans ouvrir de port réseau.

### 8.2 Recette

Les trois services sont démarrés dans leur état initial. Les scénarios s'enchaînent dans l'ordre.

| # | Scénario | Résultat attendu |
|---|---|---|
| 1 | Lister les services exposés par chaque application avec `grpcurl` | Les services sont découverts sans fournir les `.proto` |
| 2 | Lister les livres | 2 produits |
| 3 | Réapprovisionner ELEC-002 (+5 puis +3) et une nouvelle référence NEW-001 (+7) en un seul appel | 3 lignes, 15 unités, ELEC-002 = 8, NEW-001 = 7 |
| 4 | Commander 2 × BOOK-001 et 1 × ELEC-001 | Total 155,70 € ; stock BOOK-001 = 8 |
| 5 | Relire la commande du scénario 4 | Commande identique |
| 6 | Commander une référence inconnue | `NOT_FOUND`, le catalogue est identifié comme source de l'erreur |
| 7 | Commander 1 × BOOK-001 et 5 × BOOK-002 | `FAILED_PRECONDITION` ; stock BOOK-001 toujours à 8 |
| 8 | Commander sans aucune ligne | `INVALID_ARGUMENT` |
| 9 | Envoyer en lot : une commande valide, une invalide, une valide | 3 résultats dans l'ordre : succès, erreur, succès |
| 10 | Arrêter le catalogue puis commander | `UNAVAILABLE` |
| 11 | Rendre le catalogue artificiellement lent (> 2 s) puis commander | `DEADLINE_EXCEEDED` après environ 2 s |

---

## 11. Livrables

- Les quatre projets, compilables et testés par Maven.