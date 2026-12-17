# Psara

Psara is a Java 21 and Spring Boot marketplace migration built as a Maven monorepo. The implementation follows the normative requirements in [`AGENTS.md`](AGENTS.md), [`ENGINEERING_STANDARDS.md`](ENGINEERING_STANDARDS.md), and [`spring-boot-microservices-migration.md`](spring-boot-microservices-migration.md).

The project was called KhmerCraft. The code, the specification and the older records still use `khmercraft`; see [ADR-0027](docs/decisions/ADR-0027-public-name-psara.md).

## Build

Use the committed Maven Wrapper with JDK 21 or newer:

```text
./mvnw -q verify
```

Local integration tests use Docker Compose v2. See [`docs/README.md`](docs/README.md) for the project map and [`docs/agent/HANDOFF.md`](docs/agent/HANDOFF.md) for current implementation status.
