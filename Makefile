# SafePath AI — convenience wrappers around docker compose. See SETUP.md for full docs.
.DEFAULT_GOAL := help
COMPOSE := docker compose

.PHONY: help setup up down restart logs ps build ai backend dashboard db train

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
