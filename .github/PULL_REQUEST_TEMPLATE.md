## Summary

<!-- Describe the user-visible or engineering outcome in a few sentences. -->

## Linked issue

<!-- Use `Fixes #123`, `Closes #123`, or `Related to #123`. Every PR should have an issue. -->

Fixes #

## Classification

- [ ] Bug fix
- [ ] Feature or enhancement
- [ ] Refactor or maintenance
- [ ] Documentation
- [ ] Test or CI change

## Scope

- Area/component:
- Target platform(s):
- GitHub milestone: <!-- Assign the milestone in the PR sidebar. -->

## Validation

- [ ] Added or updated automated tests.
- [ ] Ran the smallest relevant test task locally.
- [ ] Ran formatting and static analysis checks.
- [ ] Verified the affected platform(s), or explained why hardware verification is not applicable.
- [ ] For UI changes: checked light/dark states, interaction, layout, and visual parity.

## Visual evidence

### Current vs expected (required)

<!-- Attach or link a compact before/after sketch, diagram, screenshot, graph, or evidence matrix.
For API, build, or other headless work, show the behavior/flow or evidence matrix. Link the
issue visual, distinguish proposed concepts from observed results, and state acceptance criteria
and verification status. Do not invent measurements or use a concept sketch in place of actual
render evidence. -->

- Current:
- Expected:
- Visual comparison:
- Acceptance criteria / verification status:

<!-- Engine rendering: the Render Evidence workflow comments before/after renders of the parity
scenarios automatically. If your change is visible somewhere those scenarios don't cover (a sample,
a UI component, a new pass), add a scenario to `RenderEvidence.kt` or attach screenshots here. -->

Render Evidence workflow (where applicable):

## Change hygiene

- [ ] This branch was created from the latest `origin/main`.
- [ ] The PR contains only changes required for this issue.
- [ ] No unrelated generated files, framework artifacts, secrets, or credentials are included.
- [ ] The title, body, branch and commits name no consumer game, its repository, or its content (a consumer is "a private consumer pack"), and nothing links to a consumer's repository, issue or PR.
- [ ] Public API or documentation changes are covered.
- [ ] The changelog was updated for user-visible sample or product changes.

## Reviewer notes

<!-- Call out risks, follow-up work, known limitations, or decisions reviewers should verify. -->
