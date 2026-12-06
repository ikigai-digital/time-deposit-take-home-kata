# Time Deposit — Kotlin Solution

The solution is implemented using Kotlin, JDK 17, Spring Boot, Spring JDBC and PostgreSQL.

The original interest calculator remains unchanged. The application adds persistent asynchronous processing, financial consistency guarantees, concurrency control, failure recovery and optional observability.

## Quick Start

### Prerequisites

- JDK 17
- Maven
- Docker with Docker Compose
- Make

All commands must be executed from the repository root.

### 1. Start the infrastructure

To start only PostgreSQL:

```bash
docker compose up -d --wait postgres
```

Alternatively, to start the complete infrastructure, including optional monitoring:

```bash
make up
```

Prometheus, Grafana and PostgreSQL Exporter are optional and are not required for the application to operate.

### 2. Run the application

```bash
make run
```

The application runs locally on port 8080. Flyway initializes the database schema and populates it with demonstration data.

### 3. Explore the API

Open [Swagger UI](http://localhost:8080/swagger-ui/index.html).

The application exposes two business endpoints:

| Method | Endpoint | Description |
|--------|----------|-------------|
| GET | `/time-deposits` | Retrieve deposits, balances and withdrawals |
| POST | `/time-deposits/update-balances` | Submit an interest payment job |

To evaluate the solution:

1. Execute the GET endpoint to inspect the initial deposit balances.
2. Execute the POST endpoint, optionally providing a reference date in `YYYY-MM-DD` format.
3. Observe the `202 Accepted` response containing the job receipt.
4. Resubmit the same request to inspect the existing job status.
5. Execute the GET endpoint again to inspect the updated balances.

The OpenAPI contract is available at [http://localhost:8080/v3/api-docs](http://localhost:8080/v3/api-docs).

### 4. Run the tests

```bash
make verify
```

This runs the unit, characterization and PostgreSQL integration tests.

Integration tests use Testcontainers and do not require the Docker Compose infrastructure to be running.

To include the optional performance tests:

```bash
make performance
```

### 5. Optional monitoring and load demonstration

Start the complete infrastructure with `make up`.

| Service | URL |
|---------|-----|
| Swagger UI | http://localhost:8080/swagger-ui/index.html |
| Application health | http://localhost:8080/actuator/health |
| Application metrics | http://localhost:8080/actuator/prometheus |
| Prometheus | http://localhost:9090 |
| Grafana | http://localhost:3000 |

Grafana is automatically provisioned with the Time Deposit dashboard.

Default local Grafana credentials:

- Username: `admin`
- Password: `kata`

To demonstrate processing at a larger scale, stop the running application and execute:

```bash
make seed-load
```

This starts the application with an additional dataset of 10,000 deposits, allowing processing throughput, worker utilization, transaction latency and database performance to be observed through Grafana.

### 6. Stop or reset the environment

Stop the application using `Ctrl+C`, then stop the infrastructure:

```bash
make down
```

To delete the local database data and restart the infrastructure:

```bash
make reset
```

**Warning:** `make reset` permanently deletes the local PostgreSQL volume.

## Further Documentation

- [Original assignment](README.md)
- [Implementation plan and architectural decisions](DESIGN.md)
- [Business assumptions and rationale](ASSUMPTIONS.md)
- [AI-assisted development methodology](AI_USAGE.md)