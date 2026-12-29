---
name: speckit-implement
description: Implement the active VELORA Spec Kit task list incrementally, safely, and with verification.
---

# Spec Kit: Implement

1. Read the constitution, active `spec.md`, `plan.md`, and `tasks.md`; inspect the current branch and working tree before changing files.
2. Work only on the existing working branch unless the user explicitly authorizes a branch change. Do not create a branch for each task.
3. Implement tasks in dependency order. Keep diffs focused and preserve upstream behavior.
4. Before editing, inspect the target files and their callers. Do not assume file paths, APIs, SDK versions, or build commands.
5. Add or update tests alongside the implementation. Cover negative paths and regressions, not only the happy path.
6. Run the narrowest relevant tests after each logical change. Run appropriate lint, type, unit, integration, and build checks before finishing.
7. Update task checkboxes only when the task's verification has actually passed.
8. Do not bypass security, permissions, protocol validation, or error reporting to make a feature appear functional.
9. Do not commit secrets, signing material, local machine files, or generated artifacts unless the project explicitly requires them.
10. If an environment or dependency blocks verification, report the exact command and failure; do not claim success.
11. Summarize files changed, tests run, results, remaining risks, and the next task.
