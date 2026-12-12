<!-- GENERATED FILE — do not edit directly.
     Edit claude-md.yaml in this repo + platform.yaml in parent,
     then run: python3 ../parent/docs/claude-md/generate.py
     Source: docs/claude-md/template.md + platform.yaml + claude-md.yaml -->

# CLAUDE.md

**Name:** casehub-desiredstate

## CaseHub Platform Context

**This repo:** Reconciliation runtime, goal compilation

**CaseHub** is a 31-repo Quarkus/Java platform for accountable multi-agent AI systems.
Four tiers:
- **Foundation:** platform, ledger, work, qhorus, eidos, neocortex, connectors, worker, ras, desiredstate, iot, pages, mosaic
- **Orchestration:** engine
- **Integration:** agency, claudony, workers, openclaw, ops, chat-app, casehub-langchain4j
- **Applications:** aml, clinical, devtown, life, drafthouse, quarkmind, soc, fsitrading, scaffold

This repo sits in the **foundation** tier.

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

---

## Work Tracking

**Issue tracking:** enabled
**Repository:** casehubio/casehub-desiredstate

All commits reference an issue — `Refs #N` or `Closes #N`. Before implementation,
check for an active issue. If none, run issue-workflow Phase 1 first.

---

## Routing

| Artifact | Destination | Notes |
|----------|-------------|-------|
| adr | project | `docs/adr/` |
| specs | project | `docs/specs/` |
| blog | project | `docs/blog/` |
| plans | workspace | stay permanently |
| handover | workspace |  |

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

**Versions:** Quarkus `3.39.3`, casehub `0.4-SNAPSHOT`. Bump together across all repos.

---

## Ordering Rule

Pruning before growing: removals (leaves before roots) → suspensions → resumptions → additions (roots before leaves). Ensures no dangling dependencies.

---

---

## Critical Gotchas

These cause silent failures — read before making changes in the relevant area.

- **`@NodeTypeId` required for YAML-addressable NodeSpec classes.** Without it, the type registry can't discover the class — silent misconfiguration.
- **`DriftPolicy` beans must declare `@Priority`.** First-EXEMPT-wins ordering is non-deterministic without it.
- **`ExemptionStore` holds one exemption per node.** A second `grant()` silently replaces the first.
- **`NodeProvisioner.supportsStatefulLifecycle()` defaults to `false`.** Without overriding, the runtime uses the stateless path (deprovision/provision) instead of suspend/resume.
- **`NoOpHumanNodeHandler` skips human-gated nodes.** If `humanGating` is set but no real handler is on the classpath, nodes are silently skipped.

---

## IntelliJ MCP Tools

Two servers available: `mcp__intellij__*` and `mcp__intellij-index__*`. Prefer IntelliJ over Bash for all code navigation. Check availability at session start.


---

## Writing Style Guide

Blog and diary entries: load `~/claude-workspace/writing-styles/blog-technical.md` before drafting.
