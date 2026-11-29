.PHONY: setup test lint
setup:
	python -m pip install -e '.[dev]'
test:
	python -m pytest
lint:
	ruff check . && mypy

docs:
	python -m pdoc src/payvouch -o docs/api --force
