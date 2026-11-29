# ADR-0001: One repository, independent language folders
Status: proposed
Context: five implementations must behave alike but be built, tested, versioned and released separately.
Decision: one repository; languages/<name> is self-contained; behaviour is shared as specification, vectors and scenarios, not as code. These are libraries, not deployed microservices.
Consequences: a shared specification change can break several languages at once, which is intended. Each language is tagged separately, for example `dotnet/v0.1.0`; Go requires `languages/go/vX.Y.Z`.
