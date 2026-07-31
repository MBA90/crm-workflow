# CRM WORKFLOW Service

A Spring Boot microservice for managing CRM WORKFLOW, backed by a PostgreSQL database with schema
managed by Liquibase.

> 📄 **New here?** For a business & solution overview of what this service does and why, see
> [**docs/BUSINESS_MODEL.md**](docs/BUSINESS_MODEL.md).

## Tech Stack

- Java 21
- Spring Boot 3.5.15 (Web, Data JPA, Validation, Security, OAuth2 Resource Server, OAuth2 Client)
- Spring Cloud OpenFeign 2025.0.3 (declarative HTTP client for outbound calls to crm-account)
- PostgreSQL (`postgresql` JDBC driver)
- Liquibase (schema migrations)
- MapStruct 1.5.5 (entity/DTO mapping)
- Lombok
- Maven

## Getting Started

### Prerequisites

- Java 21+
- Maven 3.9+ (or use the included Maven Wrapper)
- Docker & Docker Compose (for the PostgreSQL database)

### Configuration

Connection and server settings live in `src/main/resources/application.yaml`.
Defaults:

| Setting        | Default                                |
|----------------|----------------------------------------|
| Server port    | `8401`                                 |
| Datasource URL | `jdbc:postgresql://localhost:5432/crm` |
| Username       | `crm_workflow`                         |
| Schema         | `crm_workflow`                         |

Liquibase runs on startup using `classpath:db/changelog/master.xml` (context
`dev`) to create the WORKFLOW tables, sequences, and indexes. JPA `ddl-auto` is
`none` — the schema is owned entirely by Liquibase. The changelog is currently
empty; add changesets as the domain model lands.

### Database Setup

A `docker-compose.yml` at the project root starts a PostgreSQL 16 instance
(container `postgres_db`) with a superuser `admin` / `admin` and a `crm`
database, exposed on port `5432`:

```bash
docker compose up -d
```

The compose file only creates the `admin` superuser and `crm` database. The
application connects as a dedicated `crm_workflow` role that owns its own schema,
so after the container is up, create the role and schema once:

```sql

CREATE USER crm_workflow
  WITH PASSWORD 'admin';

CREATE SCHEMA crm_workflow
  AUTHORIZATION crm_workflow;

```
Run them against the `crm` database.

With the role and schema in place, Liquibase can create its tracking tables and
apply the changelog on the next application start.

### Build & Run

```bash
# Run the app
./mvnw spring-boot:run

# Build a jar
./mvnw clean package

# Run tests
./mvnw test
```

The service starts on http://localhost:8401.
## Docker

A `Dockerfile` is provided that packages the built JAR on top of an
`eclipse-temurin:21-jre-alpine` base image. Build the JAR first, then the image:

```bash
./mvnw clean package
docker build -t crm-workflow .
```

Run the container, mapping the service's port. Note the `Dockerfile` currently
exposes `8401` while the app listens on `8401`, so either update `EXPOSE` or
override the port at run time:

```bash
docker run --rm -p 8401:8401 crm-workflow
```

## 🔐 Security

This service is a pure **OAuth2 resource server** — it validates bearer JWTs
issued by a Keycloak realm on every request. There's no login flow or session
state here; Keycloak owns authentication, this service only enforces it.

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: http://localhost:8180/realms/crm-realm
```

Spring uses that issuer to auto-discover Keycloak's JWKS and verify each
token's signature, expiry, and issuer. Only `/api/**` is locked down
(`SecurityConfig`); everything else is `permitAll()`. Sessions are stateless
and CSRF is disabled — bearer tokens don't need either.

### From token to typed principal

Keycloak ships roles under `realm_access.roles`, not the `scope` claim Spring
expects by default, and hands you a raw `Jwt` rather than a domain object. Two
small converters close that gap:

| Class                       | Job                                                          |
|------------------------------|---------------------------------------------------------------|
| `KeycloakRealmRoleConverter` | maps `realm_access.roles` → `ROLE_*` authorities              |
| `UserPrincipalJwtConverter`  | builds a typed `UserPrincipal` (userId, username, email, name, department, phone, mobile) as the authentication's principal |

Anywhere in the codebase, `SecurityUtil.getUserPrincipal()`.

### Who can call what

Role names live as constants in `SecurityRoles` and are enforced per endpoint
via `@PreAuthorize`:

| Role            | Can do                                                   |
|------------------|-----------------------------------------------------------|
| `ORG_ADMIN`      | Create, view, and activate workflow definitions          |
| `SALES_REP`      | Create and submit workflow requests                       |
| `SALES_MANAGER`  | Decide (approve/reject) a request step                    |
| *any authenticated user* | View existing workflow requests                    |

## 🔗 Outbound calls to crm-account (OAuth2 Client Credentials + Feign)

Everything above is about crm-workflow as a **resource server**, validating tokens on inbound
requests. This section is the opposite direction: crm-workflow is also an OAuth2 **client**
of crm-account. The outbox poller (`OutboxPollingJob` → `OutboxAccountCreationProcessor`)
pushes approved workflow requests to crm-account's `/api/accounts` endpoint and marks them
processed via `/api/processed-events`. There's no end user in that flow — it runs from a
scheduled background job — so it authenticates with Keycloak using the **`client_credentials`**
grant, not a forwarded user token.

### 1. Token acquisition — `OAuth2ClientCredentialsConfig`

This class wires the generic Spring Security OAuth2 client machinery and is deliberately
**not** specific to crm-account — it doesn't hardcode any registration id:

| Bean | Role |
|---|---|
| `OAuth2AuthorizedClientService` | Caches issued tokens in memory, keyed by registration id + principal. |
| `OAuth2AuthorizedClientManager` | Configured with the `clientCredentials()` provider only (no auth-code, no user delegation). Fetches a token from Keycloak on first use and transparently refreshes it as it nears expiry. |

Any current or future entry under `spring.security.oauth2.client.registration.*` can obtain a
token through this one manager — it's not wired to crm-account specifically, crm-account is
just the only registration that exists today.

### 2. Registration — `application.yaml`

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          crm-account:                       # registration id — must match the Feign client's `name`
            provider: keycloak
            client-id: ${CRM_ACCOUNT_CLIENT_ID:crm-system-clinet}
            client-secret: ${CRM_ACCOUNT_CLIENT_SECRET:...}
            authorization-grant-type: client_credentials
        provider:
          keycloak:
            token-uri: ${KEYCLOAK_TOKEN_URI:http://localhost:8180/realms/crm-realm/protocol/openid-connect/token}

clients:
  crm-account:
    base-url: ${CRM_ACCOUNT_BASE_URL:http://localhost:8202}
```

`crm-account` here is a **confidential Keycloak client** (it has a secret, unlike the
resource-server side which only ever *verifies* tokens). Override per environment with
`CRM_ACCOUNT_CLIENT_ID`, `CRM_ACCOUNT_CLIENT_SECRET`, `KEYCLOAK_TOKEN_URI`, and
`CRM_ACCOUNT_BASE_URL`.

### 3. Attaching the token to requests — `OAuth2FeignClientConfig`

This is a Feign `RequestInterceptor` factory, and it is **intentionally not annotated with
`@Configuration`**. Spring Cloud OpenFeign treats a class passed to
`@FeignClient(configuration = ...)` as configuration scoped to *that Feign client's own
isolated child context*. If the class carried `@Configuration`, component scanning would
*also* register it as a normal application bean, and its `RequestInterceptor` would leak into
every Feign client in the app instead of just the ones that opt in.

At request time, the interceptor:

1. Reads the calling Feign client's own name off the outgoing request:
   `requestTemplate.feignTarget().name()`.
2. Uses that name directly as the OAuth2 **client registration id**
   (`OAuth2AuthorizeRequest.withClientRegistrationId(registrationId)`).
3. Asks the shared `OAuth2AuthorizedClientManager` for a valid access token (fetches/refreshes
   against Keycloak if the cached one is missing or expiring).
4. Sets the `Authorization: Bearer <token>` header on the outgoing Feign request.

Because the registration id comes from the Feign client's `name` rather than a hardcoded
constant, **`OAuth2FeignClientConfig` is generic and reusable**: any future Feign client can
opt into bearer-token auth by pointing `configuration = OAuth2FeignClientConfig.class` and
giving the client the same `name` as its `spring.security.oauth2.client.registration` entry —
no new interceptor class needed.

### 4. The Feign client contract

A Feign client interface declares only the outbound HTTP operations needed, with a target URL
and this shared auth config attached. Its `name` doubles as the OAuth2 registration id, so the
two must stay in sync or token acquisition fails. The URL is a plain configured address, not
service discovery.

### Config reference

| Property | Purpose | Default | Env override |
|---|---|---|---|
| `spring.security.oauth2.client.registration.crm-account.client-id` | Keycloak client id for the client-credentials grant | `crm-system-clinet` | `CRM_ACCOUNT_CLIENT_ID` |
| `spring.security.oauth2.client.registration.crm-account.client-secret` | Keycloak client secret | *(set in yaml)* | `CRM_ACCOUNT_CLIENT_SECRET` |
| `spring.security.oauth2.client.provider.keycloak.token-uri` | Keycloak token endpoint used to mint the client-credentials token | `http://localhost:8180/realms/crm-realm/protocol/openid-connect/token` | `KEYCLOAK_TOKEN_URI` |
| `clients.crm-account.base-url` | Base URL the `AccountFeignClient` sends requests to | `http://localhost:8202` | `CRM_ACCOUNT_BASE_URL` |

## CI/CD

A `Jenkinsfile` defines a declarative pipeline that:

- **Build** — runs `mvn clean package -DskipTests` and archives the resulting JAR.
- **Test** — runs `mvn test` and publishes the JUnit surefire reports.
- **Docker Build & Push** — logs in to Docker Hub, builds the image tagged with
  the Jenkins `BUILD_NUMBER`, and pushes it, then removes the local image
  afterward.

The pipeline requires JDK 21 (`jdk-21`) and Maven (`maven-3.9`) tool
installations configured in Jenkins, plus a `docker-hub-credentials`
username/password credential. The `DOCKER_HUB_USER` build parameter defaults to
`mba90` — update it to your own Docker Hub account. The pipeline still uses
`crm-workflow` for `IMAGE_NAME` and the artifact pattern
`target/crm-workflow-*.jar`, which does not match this project's artifactId
(`crm-workflow`); update both in the `Jenkinsfile`.