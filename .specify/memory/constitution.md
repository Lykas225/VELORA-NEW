# VELORA Project Constitution

**Version:** 1.0.0  
**Ratified:** 2026-12-29  
**Last Amended:** 2026-12-29

## Mission

VELORA is an independent Android messaging application built from an open-source Telegram Android codebase. The product must be clearly identified as an unofficial, independently maintained application. Project work prioritizes a stable, usable Android client before expanding its feature surface.

## Principles

### 1. User Security and Privacy Are Non-Negotiable

- MUST protect authentication material, API credentials, signing keys, and user data.
- MUST NOT commit real secrets, production signing keys, private certificates, or personal credentials.
- MUST NOT weaken Telegram protocol security or silently bypass platform security controls to make a feature appear functional.
- MUST document data access, storage, and network behavior for new features that handle user information.
- MUST treat logs, crash reports, and diagnostic bundles as potentially sensitive and redact credentials and message content.

**Rationale:** A messenger handles highly sensitive personal communication; a feature is not acceptable if it compromises account or message security.

### 2. Preserve Upstream Integrity and Licensing

- MUST retain applicable upstream copyright and license notices.
- MUST make VELORA's independent identity clear; MUST NOT present the application as the official Telegram app.
- MUST use VELORA-controlled branding and application assets for public builds.
- MUST keep upstream changes identifiable and prefer small, isolated customizations over broad rewrites.
- MUST review license obligations for every added library, copied component, or substantial code contribution.

**Rationale:** The project is based on upstream open-source code and must remain maintainable and legally transparent.

### 3. Reliability Before Feature Claims

- MUST distinguish a requested, started, connecting, connected, and failed state in user-visible flows.
- A call MUST NOT be reported as connected until the relevant signaling and media path have actually been established.
- Proxy, voice, and video features MUST expose actionable failures and MUST NOT silently remain in an indefinite connecting state.
- New network features MUST define timeout, retry, cancellation, reconnection, and offline behavior.
- MUST record reproducible diagnostics without exposing secrets or private message content.

**Rationale:** A visible success state must represent real functionality, not merely a successful button press or request submission.

### 4. Small, Traceable, Testable Changes

- Every material feature or bug fix MUST have a written specification or a concise documented rationale.
- Implementation MUST follow an explicit plan and task list for multi-step changes.
- Each task MUST identify affected areas and a verification method.
- Prefer modular changes that minimize disruption to Telegram upstream behavior.
- MUST NOT perform unrelated refactors as part of a focused fix.

**Rationale:** A large inherited Android codebase requires changes that can be reviewed, isolated, and debugged.

### 5. One Working Branch and Controlled History

- MUST continue work on the existing project working branch unless the user explicitly requests a different branch.
- MUST NOT create a new branch for every task or small change.
- MUST inspect the current branch head before writing and avoid overwriting concurrent changes.
- Group related changes into coherent commits with descriptive messages.
- MUST NOT force-push or rewrite shared history without explicit authorization.

**Rationale:** The project uses one continuous working line; unnecessary branch proliferation makes integration and build tracking harder.

### 6. Build and Device Verification

- MUST use the repository's declared Gradle, Android Gradle Plugin, JDK, SDK, and NDK constraints unless a planned upgrade is approved.
- MUST run the narrowest relevant tests after each change and a clean build for release-critical changes when the environment permits.
- MUST distinguish static inspection, unit tests, CI builds, emulator tests, and physical-device tests in reports.
- Device-specific claims MUST identify the tested device and Android version.
- MUST prioritize Samsung-device compatibility for initial validation, then broaden device coverage.
- A build artifact is not proof that registration, messaging, proxy connectivity, calls, or media transport work at runtime.

**Rationale:** Compilation catches only part of the failure surface of a messaging application.

### 7. Secrets and Release Hygiene

- MUST use development placeholders only in local/test contexts and label them clearly.
- Release signing material and service configuration MUST be supplied through secure, project-controlled mechanisms.
- MUST inspect the final diff for accidental secrets, generated files, and unrelated changes before committing.
- MUST document any manual release step that cannot be automated or verified in the current environment.

**Rationale:** Reproducible development must not turn into accidental publication of credentials or non-production configuration.

## Development Workflow

For each multi-step feature, use the Spec Kit sequence:

1. **Constitution:** apply these project rules.
2. **Specify:** define user value, scope, functional requirements, edge cases, and measurable acceptance criteria.
3. **Clarify:** resolve only ambiguities that materially affect design, safety, or acceptance.
4. **Plan:** inspect the repository and document architecture, dependencies, data flow, risks, and verification.
5. **Tasks:** break the plan into ordered, independently verifiable tasks.
6. **Implement:** execute tasks on the existing working branch and test each meaningful change.
7. **Converge:** verify every requirement against code and test evidence; fix gaps or report them as unresolved.

Small documentation-only or trivial changes may use a proportionate workflow, but MUST still be reviewed.

## Governance

- This constitution supersedes conflicting project-local development guidance unless a higher-level legal or platform requirement applies.
- Amendments MUST be explicit and recorded in this file.
- Versioning follows semantic versioning: MAJOR for incompatible governance changes, MINOR for new or materially expanded principles, PATCH for clarifications and wording corrections.
- Every feature plan and final verification report MUST identify any deviation from this constitution.
- No workflow may claim completion when required tests, device checks, or external dependencies remain unverified; those gaps MUST be stated plainly.
