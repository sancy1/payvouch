.PHONY: db-up db-down check-backlog progress test test-dotnet test-python test-java test-typescript test-go
db-up:
	docker compose up -d --wait
db-down:
	docker compose down
check-backlog:
	python3 docs/delivery/tools/validate_backlog.py
progress:
	python3 scripts/progress.py
test-dotnet:
	$(MAKE) -C languages/dotnet test
test-python:
	$(MAKE) -C languages/python test
test-java:
	$(MAKE) -C languages/java test
test-typescript:
	$(MAKE) -C languages/typescript test
test-go:
	$(MAKE) -C languages/go test
test: test-dotnet test-python test-java test-typescript test-go
