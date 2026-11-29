.PHONY: setup build test
setup:
	dotnet restore PayVouch.slnx
build:
	dotnet build PayVouch.slnx
test:
	dotnet test PayVouch.slnx

docs:
	dotnet tool restore
	dotnet docfx build docfx.json
