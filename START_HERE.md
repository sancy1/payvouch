# Start here

## 1. Read (in this order)
1. [Master implementation plan](docs/delivery/PayVouch_Master_Implementation_Plan.docx), sections 1 to 6. It is the authority on scope and order.
2. [AGENTS.md](AGENTS.md): rules for anyone, human or AI, who writes code here.
3. [PROJECT_STRUCTURE.md](PROJECT_STRUCTURE.md): where everything goes.

## 2. Confirm decision D15: the smaller first release
The recommendation is **yes**, in its provider-neutral form (ADR-0002). Release 1 (the 0.1 preview, after sprint P1.7) would be:
- no required provider: the core is proven against the fake provider; real provider adapters are optional and unverified until profiled;
- single tenant;
- no automatic retries and no ledger (both arrive in Phase 2);
- not independently reviewed, and described that way.

D15 is now recorded as Approved in [decisions.csv](docs/delivery/backlog/decisions.csv).

Also open, and due during Phase 0: the licence (D11), the name (D12), funding for an independent security review (D13) and connector reuse (D14).

## 3. Open the first sprint
[docs/delivery/prompts/P0/P0.1-S1.md](docs/delivery/prompts/P0/P0.1-S1.md)

Paste its prompt into your coding assistant, with this repository open, or give it to the engineer. P0.1-S1 produces documents only; put them in docs/product/.

## 4. Work the loop for every sprint
1. Pick a sprint whose dependencies are done ([sprints.csv](docs/delivery/backlog/sprints.csv), [tasks.csv](docs/delivery/backlog/tasks.csv)).
2. Run its prompt from docs/delivery/prompts/.
3. Review the work yourself and file [sprint evidence](docs/delivery/templates/sprint-evidence.md).
4. At the end of a phase, run the [security gate](docs/delivery/templates/security-gate.md) and [phase gate](docs/delivery/templates/phase-gate.md).
5. After editing the backlog, run `make check-backlog`.

## Before Phase 0 ends you will need
- No provider account. Provider verification uses documentation and, only if you already have access, sandbox probes (sprint P0.2-S1).
- People to interview who build payment systems (sprint P0.7; [guide](docs/delivery/templates/interview-guide.md)).

## Reading old paths in the plan and prompts
The documents are included unchanged. Some paths in them predate this folder layout. **This repository's layout wins** (it replaces plan section 5.3).

| Document says | Use |
|---|---|
| CODING_ASSISTANT.md | AGENTS.md |
| src/dotnet/, tests/dotnet/ | languages/dotnet/src/, languages/dotnet/tests/ |
| design/data-model.sql | database/design/data-model.sql |
| providers/<name>/profile.yaml | conformance/provider-profiles/<name>/profile.yaml |
| spec/ | specification/ (rules) and conformance/ (scenarios, vectors) |
| research/ | docs/research/ |
| docs/decisions | docs/architecture/decisions/ |
| prompts/, backlog/, templates/, tools/ | the same folders under docs/delivery/ |
| "the kit" | the files already in this repository |

## If you are not starting with C#
The plan and prompts name C# as the reference language. Replace it with your language when you paste a prompt, change tasks that are specific to .NET, and record the choice in docs/architecture/decisions/ (it changes decision D6).

## All documents
| Document | Purpose |
|---|---|
| [Master plan](docs/delivery/PayVouch_Master_Implementation_Plan.docx) | Scope, architecture, phases, sprints, risks |
| [Sprint prompts](docs/delivery/prompts/) | One per sprint |
| [Backlog](docs/delivery/backlog/) | Sprints, tasks, decisions, risks, traceability |
| [Templates](docs/delivery/templates/) | Evidence, gates, release checklist, threat register |
| [Specification](specification/) and [conformance](conformance/) | Draft states, errors, scenarios, provider profiles |
| [Database design](database/) | Draft schema and checks |
| [Business proposal](docs/proposal/) | Background and the case for the project |
| [Reference demonstration](docs/reference/) | Illustration only |
| [Archive](docs/archive/) | Superseded material |

Everything in specification/, conformance/ and database/design/ is a draft until its Phase 0 sprint approves it.
