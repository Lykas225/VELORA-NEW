---
name: speckit-analyze
description: Cross-check VELORA specification, plan, tasks, architecture, and code for contradictions, gaps, duplicated work, and untracked scope.
---

# Spec Kit: Analyze

1. Read the constitution and the active spec, plan, and tasks.
2. Compare requirements to planned components and tasks; compare tasks to actual code where implementation exists.
3. Identify ambiguous, conflicting, duplicated, missing, or out-of-scope items.
4. Check whether each requirement has an acceptance test and whether each task contributes to a requirement.
5. Inspect security/privacy, error paths, platform compatibility, and operational concerns relevant to the feature.
6. Report findings by severity with file/path references and recommended corrections.
7. Do not modify code unless the user also asked for implementation or fixes.
