---
name: speckit-constitution
description: Create or amend the VELORA project constitution. Use when establishing or changing durable engineering principles, architecture governance, security rules, or development standards.
---

# Spec Kit: Constitution

Work only on `.specify/memory/constitution.md`.

1. Read the current constitution and relevant repository-level guidance.
2. Classify the user's input: governance principle, wording clarification, or a separate implementation intent.
3. Do not implement application features while updating the constitution.
4. Preserve still-valid principles and use semantic versioning:
   - MAJOR: incompatible governance change.
   - MINOR: new or materially expanded principle.
   - PATCH: clarification or wording-only refinement.
5. Keep principles declarative, testable, and specific. Prefer MUST / MUST NOT / SHOULD with rationale.
6. Update the version and amendment date. Do not invent historical ratification facts.
7. Validate that no unexplained placeholders remain and that the workflow matches the document.
8. Summarize the version change, rationale, deferred implementation intents, and a suggested commit message.

The current VELORA constitution is the source of project-specific governance. Do not overwrite it with a generic template.
