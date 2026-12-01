# Annotation Reference

Platform `#@` annotations provide inline metadata for YAML documents across all desiredstate surfaces. Annotations are YAML comments that the runtime parses — they don't affect YAML structure.

## Syntax

```yaml
#@name                     # flag annotation (no arguments)
#@name(value)              # single positional argument
#@name(key=value)          # named argument
#@name(a=1, b=2)           # multiple named arguments
#@name(key=present)        # state map (present=true, absent=false)
```

## Goal Annotations

Document-level annotations placed before the `goal:` field. Extracted by `AnnotationExtractor.extract()`.

| Annotation | Arguments | Metadata key | Description |
|-----------|-----------|-------------|-------------|
| `#@cost(N)` | positional: number | `cost` (Double) | GOAP planning cost — lower cost goals are preferred |
| `#@benefit(N)` | positional: number | `benefit` (Double) | GOAP planning benefit weight |
| `#@effect(key=state, ...)` | named: state map | `effect` (Map) | GOAP world state effects — `present`/`true` or `absent`/`false` |
| `#@precondition(key=state, ...)` | named: state map | `precondition` (Map) | GOAP preconditions — required world state before execution |
| `#@on-failure(policy)` | positional: `retry`/`abort`/`skip` | `fault-policy` (String) | Fault policy for the goal's node |
| `#@approval-required` | none | — | Sets `humanGating` to `PROVISION_ONLY` on `GoalDefinition` |
| `#@condition(${expr})` | positional: expression | — | Conditional inclusion — goal skipped if expression evaluates falsy |

### Example

```yaml
#@cost(5)
#@effect(database=present)
#@precondition(network=present)
#@on-failure(retry)
#@approval-required
goal: install-database
description: "PostgreSQL installed and accepting connections"
provides:
  - "service:database"
requires:
  - network-available
satisfied-when:
  - health-check:
      url: http://localhost:5432
achieve:
  #@timeout(30s)
  - process:
      command: apt install postgresql
  #@retry(3)
  - health-check:
      url: http://localhost:5432
```

## Step Annotations

Step-level annotations placed before a step item (`- stepType:`). Extracted by `AnnotationExtractor.extractSection()` for achieve blocks and plugin sections, then passed to `Walker.resolve()` as decorators.

| Annotation | Arguments | Decorator key | Description |
|-----------|-----------|--------------|-------------|
| `#@timeout(duration)` | positional: duration string | `timeout` | Step execution timeout |
| `#@retry(N)` | positional: count | `retry` | Retry count on step failure |
| `#@audit(name)` | positional: audit label | `audit` | Audit trail label for CloudEvent enrichment |

Step annotations apply to the immediately following `- ` item and are independent per section.

## Plugin Annotations

Plugin YAML surfaces (provision, deprovision, actual-state, suspend, resume) support step annotations via `PluginParser`. Each section gets independent annotation extraction — no cross-section contamination.

```yaml
provisioner:
  provision:
    steps:
      #@timeout(30s)
      - rest-request:
          url: ${spec.url}/register
  deprovision:
    steps:
      #@timeout(60s)
      - rest-request:
          url: ${spec.url}/deregister
```

## Platform Annotations

The following annotations are defined by `casehub-platform-yaml-core` and available across all surfaces:

| Annotation | Scope | Description |
|-----------|-------|-------------|
| `#@timeout` | step | Step execution timeout |
| `#@retry` | step | Retry on failure |
| `#@description` | document/step | Human-readable description |

## Extension Points

`DomainAnnotationHandler` SPI (platform `yaml-step-runtime`) allows domains to register handlers for custom annotation names. Handlers receive the step, matching annotations, and an `AnnotationContext`. Unknown annotations produce a deduplicated warning per name.
