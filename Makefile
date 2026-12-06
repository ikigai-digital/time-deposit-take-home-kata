.DEFAULT_GOAL := help

MVN ?= mvn
MVN_SETTINGS ?= kotlin/.mvn/central-settings.xml
MVN_FLAGS ?=
COMPOSE ?= docker compose

KOTLIN_MVN = $(MVN) --settings "$(MVN_SETTINGS)" $(MVN_FLAGS) -f kotlin/pom.xml

POSTGRES_DB ?= kata
POSTGRES_USER ?= kata
POSTGRES_PASSWORD ?= kata
POSTGRES_PORT ?= 55432

export POSTGRES_DB POSTGRES_USER POSTGRES_PASSWORD POSTGRES_PORT

LOCAL_DATASOURCE = \
	SPRING_DATASOURCE_URL="$${SPRING_DATASOURCE_URL:-jdbc:postgresql://localhost:$$POSTGRES_PORT/$$POSTGRES_DB}" \
	SPRING_DATASOURCE_USERNAME="$${SPRING_DATASOURCE_USERNAME:-$$POSTGRES_USER}" \
	SPRING_DATASOURCE_PASSWORD="$${SPRING_DATASOURCE_PASSWORD:-$$POSTGRES_PASSWORD}"

.PHONY: help up down run seed-load build test verify performance logs clean reset

help:
	@printf '%s\n' \
	  'make up           Start PostgreSQL, its exporter, Prometheus and Grafana' \
	  'make down         Stop the infrastructure and keep PostgreSQL data' \
	  'make run          Run the Kotlin app on the host with demo data' \
	  'make seed-load    Add 10,000 local deposits for batch demonstrations' \
	  'make build        Package the Kotlin app' \
	  'make test         Run unit tests' \
	  'make verify       Run unit and Testcontainers integration tests' \
	  'make performance  Run verification and opt-in performance tests' \
	  'make logs         Follow the infrastructure logs' \
	  'make clean        Remove Maven build outputs' \
	  'make reset        DELETE local database data and restart the infrastructure'

up:
	$(COMPOSE) up --detach --wait

down:
	$(COMPOSE) down

run:
	$(LOCAL_DATASOURCE) $(KOTLIN_MVN) -Dspring-boot.run.profiles=demo spring-boot:run

seed-load:
	$(LOCAL_DATASOURCE) $(KOTLIN_MVN) -Dspring-boot.run.profiles=demo-load spring-boot:run

build:
	$(KOTLIN_MVN) -DskipTests package

test:
	$(KOTLIN_MVN) test

verify:
	$(KOTLIN_MVN) verify

performance:
	$(KOTLIN_MVN) -Dkata.performance=true verify

logs:
	$(COMPOSE) logs --follow

clean:
	$(KOTLIN_MVN) clean

reset:
	@printf '%s\n' 'Deleting local database data in the Compose PostgreSQL volume.'
	$(COMPOSE) down --volumes
	$(COMPOSE) up --detach --wait
