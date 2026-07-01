# SafePath AI — convenience wrappers around docker compose. See SETUP.md for full docs.
.DEFAULT_GOAL := help
COMPOSE := docker compose

.PHONY: help setup up down restart logs ps build ai backend dashboard db train seed db-dump db-restore

help: ## Show available targets
	@grep -E '^[a-zA-Z_-]+:.*?## .*$$' $(MAKEFILE_LIST) | \
		awk 'BEGIN{FS=":.*?## "}{printf "  \033[36m%-12s\033[0m %s\n", $$1, $$2}'

setup: ## Create .env from .env.example if it doesn't exist
	@test -f .env || (cp .env.example .env && echo "Created .env — now fill in your keys")

up: ## Build + start the whole stack (postgres, ai-service, backend, dashboard)
	$(COMPOSE) up --build

down: ## Stop and remove containers
	$(COMPOSE) down

restart: down up ## Restart the whole stack

logs: ## Tail logs for all services
	$(COMPOSE) logs -f

ps: ## Show running services
	$(COMPOSE) ps

build: ## Build all images
	$(COMPOSE) build

ai: ## Run only the ai-service (+ deps)
	$(COMPOSE) up --build ai-service

backend: ## Run only the backend (+ deps)
	$(COMPOSE) up --build backend

dashboard: ## Run only the dashboard
	$(COMPOSE) up --build dashboard

db: ## Start only postgres (for local single-service dev)
	$(COMPOSE) up postgres

train: ## Re-train the risk model inside the ai-service container
	$(COMPOSE) run --rm ai-service python -m training.train

seed: ## Regenerate committed seed CSVs (db/seed) from the ai-service pipeline
	$(COMPOSE) run --rm -v "$(PWD)/db/seed:/export" ai-service python -m training.export_seed --out /export

db-dump: ## Snapshot the running postgres -> db/backup/safepath.dump (commit to share)
	$(COMPOSE) exec -T postgres pg_dump -U safepath -Fc safepath > db/backup/safepath.dump

db-restore: ## Restore db/backup/safepath.dump into the running postgres
	$(COMPOSE) exec -T postgres pg_restore -U safepath -d safepath --clean --if-exists < db/backup/safepath.dump
