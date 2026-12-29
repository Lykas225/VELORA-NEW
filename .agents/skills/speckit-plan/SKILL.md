---
name: speckit-plan
description: Produce a repository-informed technical implementation plan for an approved VELORA feature specification.
---

# Spec Kit: Plan

1. Read the constitution and active feature specification. Inspect relevant source folders, build files, existing patterns, tests, and CI workflows before proposing changes.
2. Write `specs/NNN-feature-name/plan.md`.
3. State the technical context and constraints, proposed design, components/files affected, APIs and data flow, state transitions, permissions, security/privacy handling, dependencies, migration or compatibility concerns, failure handling, observability, and rollback strategy as applicable.
4. Distinguish facts discovered in the repository from assumptions and proposals.
5. Prefer the smallest design that satisfies the spec and preserves upstream behavior.
6. Identify tests and exact verification commands. Include Android build variants and device checks only when relevant and supported by the repository.
7. Include risks, alternatives considered, and any constitution deviations with justification.
8. Do not write application code or claim repository facts that were not inspected.
