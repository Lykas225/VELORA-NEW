---
name: speckit-specify
description: Turn a VELORA feature request into a testable, technology-agnostic feature specification before implementation.
---

# Spec Kit: Specify

Create exactly one feature specification per invocation.

1. Read `.specify/memory/constitution.md`, the repository README, and relevant existing specs.
2. Derive a concise kebab-case feature name and the next available three-digit feature number.
3. Create `specs/NNN-feature-name/spec.md`.
4. Describe the user problem, goals, target users, user journeys, functional requirements, non-functional requirements, key data/entities, assumptions, out-of-scope items, and measurable success criteria.
5. Requirements MUST be individually testable and phrased in user-observable terms. Keep implementation technology out of the specification unless it is an explicit project constraint.
6. Include normal, alternate, error, timeout, offline, and recovery scenarios where relevant. For messaging, network, proxy, voice, or video work, explicitly cover privacy, permissions, connection states, retry, cancellation, and reconnection.
7. Use at most three `[NEEDS CLARIFICATION]` markers, and only when a material decision has no safe or reasonable default. Do not ask the user to repeat known context.
8. Add `specs/NNN-feature-name/checklists/requirements.md` with unchecked quality checks for completeness, clarity, consistency, measurable acceptance criteria, scenario coverage, and edge cases.
9. Do not edit application source code during specification.
10. Report the created paths, key assumptions, unresolved decisions, and readiness for planning.

Never mark requirements as implemented in a specification.
