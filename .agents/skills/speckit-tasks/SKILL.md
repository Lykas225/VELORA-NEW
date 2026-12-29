---
name: speckit-tasks
description: Convert an approved VELORA implementation plan into an ordered, dependency-aware, verifiable task list.
---

# Spec Kit: Tasks

1. Read the constitution, active `spec.md`, and `plan.md`.
2. Write `specs/NNN-feature-name/tasks.md`.
3. Break work into ordered tasks with stable IDs (T001, T002, ...). Group related tasks into phases where helpful.
4. Each task MUST name the expected area/files, concrete outcome, dependencies, and a verification step.
5. Include tests for success, failure, edge, regression, and security-sensitive behavior as applicable.
6. Separate implementation, tests, documentation, build/CI, and release validation tasks.
7. Identify parallelizable tasks, but do not create extra Git branches.
8. Keep tasks small enough to verify independently; avoid artificial microtasks.
9. Add a definition of done that maps back to every functional requirement and success criterion.
10. Do not mark tasks complete before evidence exists.
