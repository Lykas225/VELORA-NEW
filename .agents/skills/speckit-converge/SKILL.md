---
name: speckit-converge
description: Independently verify that VELORA implementation matches its specification and acceptance criteria; fix gaps or report evidence-based blockers.
---

# Spec Kit: Converge

1. Read the constitution, active spec, plan, tasks, and final diff.
2. Build a requirement-to-evidence matrix. For every functional requirement and success criterion, identify implementation evidence and a test or inspection that verifies it.
3. Independently inspect changed code for correctness, error handling, privacy/security, compatibility, regressions, and maintainability.
4. Run the available automated tests and build checks. Do not substitute static inspection for runtime or device testing.
5. For Android behavior, distinguish Gradle compilation, unit/instrumentation tests, emulator checks, and physical Samsung-device checks.
6. For calls and proxy behavior, distinguish signaling success from actual media transport; require verified connection state and recovery behavior.
7. Fix in-scope gaps when safe, then rerun the affected checks. Do not broaden scope without documenting the change.
8. Mark a requirement or task complete only with evidence. Otherwise label it blocked, partial, or unverified and state why.
9. Report the requirement matrix, commands and results, device/environment coverage, unresolved risks, and an overall verdict: Converged, Partially Converged, or Not Converged.
