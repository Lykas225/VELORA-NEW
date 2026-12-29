---
name: speckit-clarify
description: Find and resolve material ambiguities in an existing VELORA feature specification before technical planning.
---

# Spec Kit: Clarify

1. Read the active feature spec, constitution, and only the repository context relevant to uncertain requirements.
2. Inspect functional scope, user roles, data lifecycle, UX states, security/privacy, integrations, failure handling, compatibility, and measurable acceptance criteria.
3. Separate material unknowns from implementation choices that can safely be decided during planning.
4. Ask at most five questions total, one at a time. Ask only when the answer can materially change architecture, behavior, test design, or release acceptance.
5. Prefer a recommendation with a brief reason and concise options. Do not repeat questions already answered in the conversation or project files.
6. Record accepted answers directly in the spec and remove resolved clarification markers.
7. Re-check the spec for contradictions, untestable language, and missing failure cases.
8. Do not implement code or silently invent high-impact product decisions.
