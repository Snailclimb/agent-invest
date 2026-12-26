SHELL := /bin/bash

.PHONY: help compile test smoke smoke-analysis verify backend-run dev-start dev-stop dev-restart dev-status

help:
	@echo "Available targets:"
	@echo "  make compile         # Compile all modules"
	@echo "  make test            # Run agent module tests"
	@echo "  make smoke           # Run smoke script (without analysis stream)"
	@echo "  make smoke-analysis  # Run smoke script with analysis flow"
	@echo "  make verify          # Compile + test"
	@echo "  make backend-run     # Install backend modules and run the Web service"
	@echo "  make dev-start       # Start local infrastructure, backend, and frontend"
	@echo "  make dev-stop        # Stop local services and preserve local data"
	@echo "  make dev-restart     # Restart all local services"
	@echo "  make dev-status      # Show local service status"

compile:
	./mvnw -q -DskipTests compile

test:
	./mvnw -q -pl agent-invest-agent -am test

smoke:
	./scripts/regression-smoke.sh

smoke-analysis:
	RUN_ANALYSIS=1 ./scripts/regression-smoke.sh

verify: compile test
	@echo "[verify] compile and tests passed"

backend-run:
	./mvnw -pl agent-invest-web -am install -DskipTests
	APP_BUILD_REVISION="$$(git describe --always --dirty --abbrev=40)" ./mvnw -pl agent-invest-web spring-boot:run -Dspring-boot.run.profiles=dev

dev-start:
	./scripts/dev.sh start

dev-stop:
	./scripts/dev.sh stop

dev-restart:
	./scripts/dev.sh restart

dev-status:
	./scripts/dev.sh status
