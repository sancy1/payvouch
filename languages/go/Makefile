.PHONY: setup test
setup:
	go mod download
test:
	go vet ./... && go test ./...

docs:
	@mkdir -p docs 2>/dev/null || true
	go doc ./... > docs/api.txt 2>&1 || true
	@echo 'API docs written to docs/api.txt'
