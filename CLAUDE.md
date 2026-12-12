# CLAUDE.md

**Name:** casehub-desiredstate

## CaseHub Platform Context

This repo is one of 31 in the CaseHub platform — a multi-repo Quarkus/Java
infrastructure stack for accountable multi-agent AI systems. You are working
in ONE repo. Other repos own adjacent capabilities. Before designing anything,
check what already exists and where boundaries are.

**Pre-release discipline:**
- Best design is paramount — APIs can change across repos. No backward compatibility constraints.
- Right work in the right repo. Check platform docs first: does this already exist? Is this the right owner?
- Check decisions against the platform for coherence. Don't reinvent what another repo provides.

**Documentation — read via parent, write locally:**

Read all docs — including this repo's — through parent:
- `../parent/docs/INDEX.md` — start here, links to every repo and topic
- `../parent/docs/brief/PLATFORM-BRIEF.md` — full capability catalog
- `../parent/docs/repos/<name>/` — any repo's guides via submodule
- GitHub fallback: `https://raw.githubusercontent.com/casehubio/parent/main/docs/`

Parent aggregates all 31 repos as submodules under `docs/repos/<name>/`.
That includes this repo — don't follow links back into your own repo
through parent; you're already here.

Parent is READ-ONLY. Never commit or write to parent.

Write guide updates to this repo's local copies:
- `docs/guides/consumer-guide.md`
- `docs/guides/contributor-guide.md`

CI syncs local guides into parent's copies automatically.

---

## Project Type

**Type:** java

**Role:** Foundation-tier generic desired-state management runtime. Domain-agnostic —
knows about graphs, nodes, planners, reconciliation loops, and fault policy primitives.
Domains plug in via SPIs.

---

## Work Tracking

**Issue tracking:** enabled
**Repository:** casehubio/casehub-desiredstate

All commits reference an issue — `Refs #N` or `Closes #N`.

---

## Routing

| Artifact       | Destination | Notes |
|----------------|-------------|-------|
| adr            | project     | `docs/adr/` |
| specs          | project     | `docs/specs/` |
| blog           | project     | `docs/blog/` |
| plans          | workspace   | stay permanently |
| handover       | workspace   | |

---

## Documentation Index

| Topic | Document | Section |
|-------|----------|---------|
| Full module structure | `docs/guides/contributor-guide.md` | §Full Module Structure |
| Graph internals (planner, loop, fault) | `docs/guides/contributor-guide.md` | §Internal Architecture |
| Engine adapter architecture | `docs/guides/contributor-guide.md` | §Engine Adapter Architecture |
| Bridge adapter architecture | `docs/guides/contributor-guide.md` | §Bridge Adapter Architecture |
| CBR internals | `docs/guides/contributor-guide.md` | §CBR Internals |
| Core extraction pattern | `docs/guides/contributor-guide.md` | §Core Extraction Pattern |
| Dependencies | `docs/guides/contributor-guide.md` | §Dependencies |
| Consumer SPIs & key abstractions | `docs/guides/consumer-guide.md` | §Key Abstractions |
| Lifecycle management | `docs/guides/consumer-guide.md` | §Lifecycle Management |
| Cross-domain composition | `docs/guides/consumer-guide.md` | §Cross-Domain Composition |
| Spring Boot integration | `docs/guides/consumer-guide.md` | §Spring Boot Integration |
| Bridge adapters (Terraform, Ansible) | `docs/guides/consumer-guide.md` | §Bridge Adapters |
| Testing plugins | `docs/guides/consumer-guide.md` | §Testing Plugins |
| Architecture & design decisions | `ARC42STORIES.MD` | — |
| Research doc | `docs/research/2026-06-07-desired-state-management-research.md` | — |
| Design spec | `docs/specs/2026-06-12-generic-runtime-design.md` | — |

---

## Build & Test

```bash
mvn --batch-mode install                 # install all modules
mvn --batch-mode deploy -DskipTests      # CI only
```

**Use `mvn` not `./mvnw`** — wrapper not configured.

---

## Ordering Rule

Pruning before growing: removals (leaves before roots) → suspensions → resumptions → additions (roots before leaves). Ensures no dangling dependencies.

---

## Critical Gotchas

- **`@NodeTypeId` required for YAML-addressable NodeSpec classes.** Without it, the type registry can't discover the class — silent misconfiguration.
- **`DriftPolicy` beans must declare `@Priority`.** First-EXEMPT-wins ordering is non-deterministic without it.
- **`ExemptionStore` holds one exemption per node.** A second `grant()` silently replaces the first.
- **`NodeProvisioner.supportsStatefulLifecycle()` defaults to `false`.** Without overriding, the runtime uses the stateless path (deprovision/provision) instead of suspend/resume.
- **`NoOpHumanNodeHandler` skips human-gated nodes.** If `humanGating` is set but no real handler is on the classpath, nodes are silently skipped.

---

## IntelliJ MCP Tools

Two servers available: `mcp__intellij__*` and `mcp__intellij-index__*`. Prefer
IntelliJ over Bash for all code navigation. Check availability at session start.

---

## Writing Style Guide

Blog and diary entries: load `~/claude-workspace/writing-styles/blog-technical.md` before drafting.
