# HackTheSnackDB

REST API and database for [HackTheSnack](https://github.com/danilomonge/HackTheSnack), the web app that reverse-engineers the recipe of a supermarket product from its ingredient list.

The API stores the **products**, their **ingredients**, the **recipes** (which ingredients a product contains) and every saved **evaluation** (the estimated percentage of each ingredient). The HackTheSnack frontend uses it for *Search / autofill*, *Save*, *My Recipes* and *Statistics*. It also serves the **nutrition facts** of the nutrition dialog from USDA FoodData Central (the only external API it calls), so the API key never reaches the browser.

| | |
|---|---|
| Live API | `https://fakethesnackdb-api.onrender.com/user-management` |
| API docs (Swagger UI) | `https://fakethesnackdb-api.onrender.com/user-management/swagger-ui.html` |
| Health check | `https://fakethesnackdb-api.onrender.com/user-management/actuator/health` |
| Database | PostgreSQL 17 on **Supabase** (free plan), region `us-west-2` (Oregon), next to the API |
| Hosting | **Render** free web service (Docker), region Oregon |

> Render's free plan stops a service after 15 minutes without traffic, and starting again takes about a minute. The API keeps itself awake around the clock by calling its own health URL every 10 minutes (`KeepAwakePinger`, env `KEEP_AWAKE_URL`, window `KEEP_AWAKE_FROM_HOUR=0` – `KEEP_AWAKE_UNTIL_HOUR=24`). It is the workspace's only free service, so that is at most 744 instance hours a month, inside Render's 750 free hours. If you add another free service, narrow the window (e.g. 6–23). An hourly [`keepalive`](.github/workflows/keepalive.yml) run is a backup wake-up after restarts.

---

## Architecture

```
Browser (GitHub Pages, Flet/Pyodide)
        │  HTTPS + CORS
        ▼
Render: Spring Boot API  (this repo, Docker) ──▶ USDA FoodData Central
        │  JDBC over TLS, Supabase session pooler (IPv4)
        ▼
Supabase: PostgreSQL  (schema in src/main/resources/db/schema.sql)
```

* **Spring Boot 4.2 / Java 17**, Spring Data JPA (Hibernate 7), HikariCP, Log4j2, springdoc-openapi.
* The database schema is owned by [`schema.sql`](ms-java-user-management-pecus/src/main/resources/db/schema.sql). Hibernate runs with `ddl-auto=validate`: it never changes tables, it only checks that the entities match them on startup.
* `DataInitializer` makes sure the `DEFAULT` brand/category/subcategory rows (id 1) exist on every start.
* Rows are never physically deleted. `DN_ACTIVO = false` marks them as removed (soft delete).

### Repository layout

```
HackTheSnackDB/
├── Dockerfile                    # multi-stage build used by Render
├── render.yaml                   # Render Blueprint (service + env vars)
├── .github/workflows/
│   ├── ci.yml                    # build + integration tests on every push / PR
│   └── keepalive.yml             # hourly wake-up; Supabase never pauses
└── ms-java-user-management-pecus/
    ├── pom.xml
    └── src/
        ├── main/java/de/pecus/api/
        │   ├── controllers/      # REST endpoints
        │   ├── services/         # business rules (validation, upper-casing, duplicates)
        │   ├── repositories/     # Spring Data JPA queries
        │   ├── entities/         # JPA entities (tables)
        │   ├── vo/               # request / response objects
        │   ├── config/           # CORS, JPA, start-up data
        │   └── util/, error/, …  # helpers and error messages
        ├── main/resources/
        │   ├── application.yml   # configuration (all env-driven)
        │   └── db/schema.sql     # database schema + default rows
        └── test/java/…           # unit tests and API integration tests (Testcontainers)
```

---

## Accounts

Reading is public, except for [private products](#private-products) and photos that wait for a review; every write needs `Authorization: Bearer <token>`.

| Request | Result |
|---|---|
| `POST /auth/register` `{"username","password"}` | 201 `{"token","username"}`; 409 if the name is taken |
| `POST /auth/login` | 200 `{"token","username"}`; 401 if wrong |
| `POST /auth/logout` | 204 |

A product (with its ingredient list and saved versions) can only be changed by the account that created it (403 otherwise). Products saved before accounts existed have no owner and are read-only. Passwords are stored as salted PBKDF2 hashes, tokens as SHA-256 hashes valid for 30 days; `/auth` allows 10 requests per minute and client. There is no e-mail, so no password recovery. The tables are created on start-up.

## API

Base URL: `…/user-management`. Every response has the shape

```json
{ "success": true, "errors": [], "data": …, "totalRows": 1 }
```

Errors return `success: false` and a list of `{ "code", "key", "message" }`, with status 400 (validation, duplicate, unknown id), 404 (not found) or 500. Rate and size limits answer with `{"detail": "..."}` (see [Limits](#limits)).

The app has no accounts, so the API offers no way to edit or delete products, ingredients or evaluations; the only removal is taking an ingredient off a product (`/recipe/deleteByProduct`).

### Products and ingredients

Names are stored in upper case and must be unique among active rows (max. 100 characters, longer ones are cut). `/ingredient` is an alias of `/substance`.

| Method | Path | Description |
|---|---|---|
| `POST` | `/product` | Create `{"name", "descripcion", "idBrand", "idCategory", "idSubCategory"}` (ids default to 1) → `201 {data: id}` |
| `GET` | `/product/detail?name=` or `?id=` | One product |
| `GET` | `/product/list?page=1&size=100&name=` | Products whose name contains `name` (empty = all) |
| `POST` | `/ingredient` | Create `{"name", "description"}` → `201 {data: id}` |
| `GET` | `/ingredient/detail?name=` or `?id=` | One ingredient |
| `GET` | `/ingredient/list?page=1&size=500&name=` | Ingredients |

Both lists take optional `page` (default 1), `size` (default 10, at most 500), `orderBy` (`id`, `name`, `descripcion` for products / `description` for ingredients) and `orderType` (`asc`, `desc`); other values are a `400`. Searching by `name` ignores case and accents (`cafe` finds `CAFÉ`).

### Recipes (product ↔ ingredient)

| Method | Path | Description |
|---|---|---|
| `POST` | `/recipe/save` | Save a generated recipe in **one transaction**: `{"productName", "items": [{"name", "ingredientMeanPercentage", "ingredientStdPercentage"}]}` creates the product and new ingredients, makes the ingredient list match the items and stores an evaluation → `201 {data: {productId, evaluationId, ingredientIds, recipeIds}}`; nothing is stored if it is refused. This is what *Save* uses |
| `POST` | `/recipe` | Associate `{"idProduct", "idIngredient"}` → `201 {data: idRecipe}`. `400 DUPLICATED_ERROR` if already associated; a removed association is re-activated with its old id |
| `GET` | `/recipe/list?id={idProduct}` | Active ingredients of a product in label order (as in the latest saved evaluation; ingredients added afterwards follow in insertion order): `idRecipe, idProduct, idIngredient, nameIngredient` |
| `GET` | `/recipe/detailRecipeByProduct?idProduct=&idIngredient=` | One association |
| `DELETE` | `/recipe/deleteByProduct?idProduct=&idIngredient=` | Remove an ingredient from a product (soft delete) |

### Evaluations (saved recipe estimations)

| Method | Path | Description |
|---|---|---|
| `POST` | `/evaluation` | Save one estimation run (see below) → `201 {data: evaluationId}` |
| `GET` | `/evaluation/listResult?idProduct=&idIngredient=` | Result lines filtered by product, ingredient or both, with `ingredientName`, `productName`, `evaluationDate` |

```json
POST /evaluation
{
  "idProduct": 1,
  "resultList": [
    { "recipeId": 1, "ingredientId": 1, "ingredientMeanPercentage": 85.71, "ingredientStdPercentage": 1.2 },
    { "recipeId": 2, "ingredientId": 2, "ingredientMeanPercentage": 14.29, "ingredientStdPercentage": 1.2 }
  ]
}
```

`/evaluation/listResult` returns at most the newest 5000 lines. The evaluation and all its lines are written in one transaction. `resultList` has at most 100 items; percentages are numbers from 0 to 100; every `recipeId` must be the active association of that product with that `ingredientId` (otherwise `400`).

### Description and photo of a product

Everyone can see the description and the reviewed photo of a public product; only the account that created the product can change them. The table `product_details` is created on start-up. Uploaded photos are scaled to at most 900 pixels and saved as a new JPEG (about 100 KB), which also removes metadata such as the location.

| Method | Path | Description |
|---|---|---|
| `GET` | `/product/{id}/details` | `{"data": {"description", "photoVersion", "editable"}}`; `photoVersion` is `null` without a photo, `editable` is true for the owner, who also gets `private`, `photoPending` and `photoKey` |
| `POST` | `/product/{id}/description` | `{"description"}`, at most 1000 characters, empty removes it → `204` |
| `GET` | `/product/{id}/photo` | The photo (`image/jpeg`) or `404`; add `?v={photoVersion}` so that caches never show an old one. A photo that is not public (waiting for review, or of a private product) needs `&key={photoKey}` |
| `GET` | `/product/photos` | `{"data": {"{id}": photoVersion}, "keys": {"{id}": photoKey}}` of all photos the caller can see; `keys` only has those that are not public |
| `POST` | `/product/{id}/photo-ticket` | `{"data": {"ticket"}}`, valid once within 10 minutes |
| `PUT` | `/product/photo/{ticket}` | The JPEG or PNG file as the body → `204`. Needs no login, because the web app's file picker cannot send one |
| `DELETE` | `/product/{id}/photo` | Remove the photo → `204` |
| `GET` | `/photos/pending` | Moderators: `{"data": [{"productId", "name", "photoVersion", "photoKey"}]}` of the photos to review; `403` for everyone else |
| `POST` | `/product/{id}/photo-review` | Moderators: `{"photoVersion", "approved"}`; `false` removes the photo → `204`, `409` if the owner has changed it in the meantime |

#### Photo review

A new photo is only shown to its owner until a moderator approves it in the web app (*Account*). Photos of moderators need no review. Moderators are appointed in the database, for example in the Supabase SQL editor:

```sql
UPDATE app_user SET dn_moderator = true WHERE dx_username = 'their user name';
```

### Private products

A private product is only in the answers for the account that created it: lists, details, recipes, evaluations, nutrition facts and photos. Everyone else gets the same answer as for a product that does not exist. Names are unique among public products and among the private ones of each account.

| Method | Path | Description |
|---|---|---|
| `POST` | `/recipe/save` with `"private": true` | Saves the recipe as a private product. Without it, a product keeps the visibility it has; the answer contains `private` |
| `POST` | `/product/{id}/privacy` | `{"private": bool}`, owner only → `204`, `409` if a public product has the name |

### Nutrition dialog (USDA)

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/nutrition?ingredient=sugar` | `{"data": {name, kcal, carbs, fat, protein, sodium (mg), per: "100g"}}` or `{"data": null}`. Common ingredients have a hand-picked generic food in `FoodNames` (`cumin` finds `Spices, cumin seed`). Others: exact (case-insensitive) matches among USDA branded foods, otherwise the generic food with the same words (`palm oil` finds `Oil, palm`). Pure substances (dextrose, citric acid, water, …) come from `PureSubstances`, calculated with the EU energy factors; every value is the median over all matches, or `null` if none of them lists it |
| `GET` | `/product/nutrition` | `{"data": {"{id}": {kcal, fat, carbs, protein, sodium (mg), incomplete, missing, missingShare}}}`: values per 100 g of every product, calculated from its newest saved recipe and stored in `product_nutrition` (created on start-up). `missing` lists ingredients without data, `missingShare` their percentage; for nutrients in `incomplete` the real value may be higher. Calculated in the background after a recipe is saved and again after 30 days; a product appears once it is calculated |
| `GET` | `/health` | `{"ok": true}` (the web app pings it on start-up) |

USDA results (also "no match") are cached in memory for 24 h. Errors are `{"detail": "..."}` with status 400 (invalid input), 429 (limit reached), 503 (`USDA_API_KEY` missing) or 502 (USDA failed). Neither URLs nor keys appear in them.

### Limits

Kept in memory, so they reset on restart. A `429` carries `Retry-After`.

| Limit | Default | Setting (`app.limits.*`) |
|---|---|---|
| `/api/nutrition` per client address and minute | 60 | `nutrition-per-minute` |
| `/api/nutrition` per client address and hour | 300 | fixed |
| Writes (`POST`, `DELETE`) per client address and minute (saving a recipe is one write) | 400 | `writes-per-minute` |
| Calls to USDA per hour, all clients together (cache hits are free) | 900 | `upstream-per-hour` |
| Request body (`413`) | 64 KiB | `max-body-bytes` |
| Uploaded photo (`413`) | 10 MiB | `max-photo-bytes` |
| Photos in total (`507`) | 1500 | fixed |

The client address is `CF-Connecting-IP` (set by Cloudflare in front of Render), else the first `X-Forwarded-For` entry, else the connection's address.

### Operations

| Path | Description |
|---|---|
| `/actuator/health` | `{"status":"UP"}` when the API and the database are reachable (used by Render) |
| `/swagger-ui.html`, `/v3/api-docs` | Interactive documentation / OpenAPI spec |

---

## Configuration

Everything is configured through environment variables (see [`application.yml`](ms-java-user-management-pecus/src/main/resources/application.yml)).

| Variable | Default | Purpose |
|---|---|---|
| `DB_URL` | built from `PGHOST`/`PGPORT`/`PGDATABASE` (localhost:5432/postgres) | JDBC URL |
| `DB_USERNAME` | `PGUSER` or `postgres` | Database user |
| `DB_PASSWORD` | `PGPASSWORD` or `postgres` | Database password |
| `DB_POOL_SIZE` | `3` | Max. HikariCP connections |
| `CORS_ALLOWED_ORIGINS` | `https://danilomonge.github.io,http://localhost:*,http://127.0.0.1:*` | Origins allowed to call the API from a browser |
| `PORT` | `8087` | HTTP port (Render sets it automatically) |
| `JPA_DDL_AUTO` | `validate` | Leave as is in production |
| `USDA_API_KEY` | empty | USDA FoodData Central key for `/api/nutrition` (free at https://fdc.nal.usda.gov/api-key-signup) |
| `KEEP_AWAKE_URL` | empty (off) | Public health URL the API pings every 10 min to stay awake on Render's free plan |
| `KEEP_AWAKE_ZONE`, `KEEP_AWAKE_FROM_HOUR`, `KEEP_AWAKE_UNTIL_HOUR` | `Europe/Berlin`, `6`, `23` | Daily window for those pings. Production uses `0`–`24` (always awake, ≤ 744 of the 750 free hours) because the API is the workspace's only free service |

---

## Database on Supabase

1. Create a project in the [Supabase dashboard](https://supabase.com/dashboard) (free plan).
2. Open **SQL Editor**, paste the contents of [`schema.sql`](ms-java-user-management-pecus/src/main/resources/db/schema.sql) and run it. Re-running it is safe.
3. Open **Connect → Session pooler** and copy host, port, user and password. Use the *session* pooler: it supports IPv4 (Render has no IPv6) and prepared statements.
4. Set these variables on the Render service:

   ```
   DB_URL=jdbc:postgresql://aws-<n>-<region>.pooler.supabase.com:5432/postgres?sslmode=require
   DB_USERNAME=postgres.<project-ref>
   DB_PASSWORD=<database password>
   ```

   Copy the host exactly as the dashboard shows it (for example `aws-1-us-west-2.pooler.supabase.com`); the `aws-0` / `aws-1` prefix differs between projects.

The tables have row-level security enabled without policies, and `schema.sql` revokes every table privilege from the `anon` and `authenticated` roles. Supabase's public Data API therefore answers `permission denied` for these tables; only this API, which connects as the table owner, can read or write them.

Free Supabase projects pause after 7 days without activity. The [`keepalive`](.github/workflows/keepalive.yml) workflow prevents that: every run queries the database through the API. The API's self-pings keep it running around the clock, which stays inside Render's 750 free hours per workspace as long as it is the only free service there.

---

## Run locally

Requirements: Java 17, Maven 3.9, a PostgreSQL 14+ server (or Docker).

```bash
# 1. Database
docker run -d --name hackthesnack-db -e POSTGRES_PASSWORD=postgres -p 5432:5432 postgres:15
psql postgresql://postgres:postgres@localhost:5432/postgres -f ms-java-user-management-pecus/src/main/resources/db/schema.sql

# 2. API on http://localhost:8087/user-management
cd ms-java-user-management-pecus
mvn spring-boot:run
```

Point the frontend at it with `USER_MANAGEMENT_BASE_URL=http://localhost:8087/user-management`.

With Docker only:

```bash
docker build -t hackthesnackdb-api .
docker run -p 8087:8087 -e DB_URL=jdbc:postgresql://host.docker.internal:5432/postgres hackthesnackdb-api
```

## Tests

```bash
cd ms-java-user-management-pecus
mvn verify
```

The integration tests start a disposable PostgreSQL container (Testcontainers, so Docker must be running), apply `schema.sql`, and exercise every endpoint the frontend uses. CI runs them on every push and pull request.

## Deployment

Render's own auto-deploy is off (`autoDeploy: false` in `render.yaml`). Every push to `main` runs CI; when the tests pass, its `deploy` job calls the service's Render **Deploy Hook** (repository secret `RENDER_DEPLOY_HOOK_URL`, copied from Render → *fakethesnackdb-api* → *Settings* → *Deploy Hook*). The secret is configured, so merging into `main` deploys the API; *Actions → CI → Run workflow* on `main` redeploys without a code change. Without the secret the job only prints a warning and the deploy is started from the Render dashboard (*Manual Deploy*). Render builds the Docker image and waits for `/user-management/actuator/health` before switching traffic to the new version.

## Authors

Emilio Ribelles, Danilo Monge, Jana Danner and Katja Greiffenhagen. University of Tübingen team project.
