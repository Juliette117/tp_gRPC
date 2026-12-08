# Microservices gRPC avec Spring Boot

Boutique composée de trois services Spring Boot 4.2 qui communiquent en gRPC : catalogue, inventaire et commandes. Le sujet détaillé se trouve dans [enonce.md](enonce.md).

## Architecture

| Projet | Rôle | Port gRPC |
|---|---|---|
| `shop-proto` | Messages et stubs Java partagés | Aucun |
| `catalog-service` | Référentiel des produits | `9091` |
| `inventory-service` | Stocks et réservations | `9092` |
| `order-service` | Commandes, client du catalogue et de l'inventaire | `9093` |

Les contrats sont dans [shop-proto/src/main/proto](shop-proto/src/main/proto). Leurs packages contiennent `v1`. Les montants utilisent des centimes entiers avec une devise, par exemple `3290` et `EUR` pour 32,90 €. En JSON Protobuf, les champs `int64`, dont les montants, sont généralement affichés comme des chaînes.

| Service | Méthode | Type d'appel |
|---|---|---|
| `shop.catalog.v1.CatalogService` | `GetProduct` | Unary |
| | `ListProducts` | Server streaming |
| `shop.inventory.v1.InventoryService` | `GetStock` | Unary |
| | `Reserve` | Unary |
| | `ReserveBatch` | Unary, réservation atomique de plusieurs lignes |
| | `Restock` | Client streaming |
| `shop.order.v1.OrderService` | `CreateOrder` | Unary |
| | `GetOrder` | Unary |
| | `BatchOrders` | Bidirectional streaming |

## Prérequis

- JDK 21 ou +
- Maven 3.9.6 ou +

Vérifier l'environnement Java utilisé par Maven :

```bash
java -version
mvn -version
```

## Compilation et tests

Depuis la racine du dépôt :

```bash
mvn clean install
```

Cette commande génère les stubs, compile les projets, exécute les tests et installe les quatre artefacts dans le dépôt Maven local. `shop-proto` produit un JAR de bibliothèque ; les trois applications produisent des JAR exécutables.

## Démarrage

Après compilation, ouvrir trois terminaux à la racine du dépôt. Lancer une application par terminal et laisser chaque processus actif.

Terminal 1, catalogue :

```bash
java -jar catalog-service/target/catalog-service-1.0.0-SNAPSHOT.jar
```

Terminal 2, inventaire :

```bash
java -jar inventory-service/target/inventory-service-1.0.0-SNAPSHOT.jar
```

Terminal 3, commandes :

```bash
java -jar order-service/target/order-service-1.0.0-SNAPSHOT.jar
```

Les appels locaux utilisent `-plaintext`, car TLS n'est pas activé dans cette configuration.

Les données sont conservées en mémoire. Un redémarrage de l'inventaire rétablit les stocks initiaux ; un redémarrage des commandes efface les commandes enregistrées. Avant de commencer une nouvelle recette, redémarrer les trois applications pour retrouver un état cohérent.

## Configuration

Les paramètres sont définis dans les fichiers `src/main/resources/application.yaml` de chaque service.

| Paramètre | Valeur par défaut | Utilisation |
|---|---|---|
| `spring.grpc.server.port` | `9091`, `9092` ou `9093` | Port du service concerné |
| `CATALOG_GRPC_TARGET` | `static://localhost:9091` | Adresse du catalogue utilisée par les commandes |
| `INVENTORY_GRPC_TARGET` | `static://localhost:9092` | Adresse de l'inventaire utilisée par les commandes |
| `DEPENDENCY_TIMEOUT` | `2s` | Délai maximal de chaque appel sortant des commandes |

## Interface dans le navigateur

Une fois les services démarrés, lancer l'interface souhaitée dans un terminal supplémentaire :

```bash
grpcui -plaintext -port 8080 localhost:9091
```

Ouvrir l'URL affichée dans le terminal. Sélectionner `shop.catalog.v1.CatalogService`, puis `GetProduct`, renseigner `sku` avec `BOOK-001` et cliquer sur **Invoke**.

Pour explorer les deux autres services, lancer chaque commande dans un terminal distinct :

```bash
grpcui -plaintext -port 8081 localhost:9092
```

```bash
grpcui -plaintext -port 8082 localhost:9093
```

## Scénarios avec grpcurl

<details>
<summary>1 Découvrir les services</summary>

```bash
grpcurl -plaintext localhost:9091 list
grpcurl -plaintext localhost:9092 list
grpcurl -plaintext localhost:9093 list
```

Résultat attendu : les services `CatalogService`, `InventoryService` et `OrderService` apparaissent sur leurs ports respectifs. Les services techniques de réflexion et de santé peuvent aussi apparaître.

</details>

<details>
<summary>2 Lister les livres</summary>

```bash
grpcurl -plaintext -d '{"category":"CATEGORY_BOOK"}' \
  localhost:9091 shop.catalog.v1.CatalogService/ListProducts
```

Résultat attendu : deux messages, pour `BOOK-001` et `BOOK-002`. Un corps vide `{}` permet de lister les cinq produits.

</details>

<details>
<summary>3 Réapprovisionner plusieurs références</summary>

```bash
grpcurl -plaintext -d @ localhost:9092 shop.inventory.v1.InventoryService/Restock <<'JSON'
{"sku":"ELEC-002","quantity":5}
{"sku":"ELEC-002","quantity":3}
{"sku":"NEW-001","quantity":7}
JSON
```

Résultat attendu : `lineCount` vaut `"3"`, `totalUnits` vaut `"15"` et `finalStockLevels` contient `ELEC-002 = 8` et `NEW-001 = 7`.

</details>

<details>
<summary>4 Créer une commande</summary>

```bash
grpcurl -plaintext -d '{
  "customer":{"id":"CLIENT-001","name":"Juliette"},
  "lines":[{"sku":"BOOK-001","quantity":2},{"sku":"ELEC-001","quantity":1}]
}' localhost:9093 shop.order.v1.OrderService/CreateOrder | tee /tmp/tp-grpc-order.json
```

Résultat attendu : un identifiant, les réservations, le statut `ORDER_STATUS_CREATED`, la date et un total de `"15570"` centimes, soit 155,70 €.

Vérifier le stock :

```bash
grpcurl -plaintext -d '{"sku":"BOOK-001"}' \
  localhost:9092 shop.inventory.v1.InventoryService/GetStock
```

Résultat attendu : `availableQuantity = 8`.

</details>

<details>
<summary>5 Relire la commande</summary>

```bash
ORDER_ID=$(jq -r '.id' /tmp/tp-grpc-order.json)
grpcurl -plaintext -d "{\"orderId\":\"$ORDER_ID\"}" \
  localhost:9093 shop.order.v1.OrderService/GetOrder
```

Résultat attendu : la commande identique à celle du scénario 4, avec le même identifiant et la même date.

</details>

<details>
<summary>6 Commander une référence inconnue</summary>

```bash
grpcurl -plaintext -d '{
  "customer":{"id":"CLIENT-001"},
  "lines":[{"sku":"UNKNOWN","quantity":1}]
}' localhost:9093 shop.order.v1.OrderService/CreateOrder
```

Résultat attendu : `NOT_FOUND`, avec `catalog-service` dans la description de l'erreur.

</details>

<details>
<summary>7 Vérifier la réservation tout ou rien</summary>

```bash
grpcurl -plaintext -d '{
  "customer":{"id":"CLIENT-001"},
  "lines":[{"sku":"BOOK-001","quantity":1},{"sku":"BOOK-002","quantity":5}]
}' localhost:9093 shop.order.v1.OrderService/CreateOrder

grpcurl -plaintext -d '{"sku":"BOOK-001"}' \
  localhost:9092 shop.inventory.v1.InventoryService/GetStock
```

Résultat attendu : la commande échoue avec `FAILED_PRECONDITION` provenant de `inventory-service`. Le stock de `BOOK-001` reste à 8.

</details>

<details>
<summary>8 Commander sans ligne</summary>

```bash
grpcurl -plaintext -d '{"customer":{"id":"CLIENT-001"},"lines":[]}' \
  localhost:9093 shop.order.v1.OrderService/CreateOrder
```

Résultat attendu : `INVALID_ARGUMENT`.

</details>

<details>
<summary>9 Passer des commandes en lot</summary>

```bash
grpcurl -plaintext -d @ localhost:9093 shop.order.v1.OrderService/BatchOrders <<'JSON'
{"customer":{"id":"CLIENT-001"},"lines":[{"sku":"BOOK-001","quantity":1}]}
{"customer":{"id":"CLIENT-001"},"lines":[]}
{"customer":{"id":"CLIENT-001"},"lines":[{"sku":"ELEC-001","quantity":1}]}
JSON
```

Résultat attendu : trois résultats dans l'ordre, contenant `order`, puis `error`, puis `order`. L'erreur intermédiaire a le code numérique gRPC `3` (`INVALID_ARGUMENT`) et `sourceService = "order-service"`. Elle ne termine pas le flux.

</details>

<details>
<summary>10 Arrêter le catalogue</summary>

Arrêter uniquement le catalogue avec `Ctrl+C` dans son terminal, puis exécuter :

```bash
grpcurl -plaintext -d '{
  "customer":{"id":"CLIENT-001"},
  "lines":[{"sku":"BOOK-001","quantity":1}]
}' localhost:9093 shop.order.v1.OrderService/CreateOrder
```

Résultat attendu : `UNAVAILABLE`, avec `catalog-service` comme source.

</details>

<details>
<summary>11 Simuler un catalogue lent</summary>

Pour réaliser ce scénario sans modifier le code, relancer le catalogue avec le débogage JVM :

```bash
java -agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:5005 \
  -jar catalog-service/target/catalog-service-1.0.0-SNAPSHOT.jar
```

Dans IntelliJ, attacher une configuration **Remote JVM Debug** à `localhost:5005`. Poser un point d'arrêt au début de `getProduct` dans [CatalogGrpcService.java](catalog-service/src/main/java/com/example/shop/catalog/CatalogGrpcService.java), avec suspension du thread. Conserver l'inventaire et les commandes en exécution.

Exécuter à nouveau la commande du scénario 10 et laisser le thread du catalogue suspendu plus de deux secondes. Résultat attendu : `DEADLINE_EXCEEDED` après environ deux secondes, avec `catalog-service` comme source. Reprendre ensuite l'exécution et retirer le point d'arrêt.

Le comportement de délai est également couvert par un test utilisant un catalogue simulé qui ne répond pas :

```bash
mvn -pl order-service -am verify \
  '-Dit.test=OrderServiceIT#stopsWaitingForASlowCatalogAfterTwoSecondsAndCanCallAgain'
```

</details>
