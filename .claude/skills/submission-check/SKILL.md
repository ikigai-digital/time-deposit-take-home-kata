---
name: submission-check
description: Audit the repository against the assignment's README before it is submitted.
disable-model-invocation: true
---

# Submission check

1. Extract every requirement from `README.md`: What you must build, Constraints and limitations, Code
   quality, AI-assisted development, Assumptions, Submission. Done when every bullet and table row in
   those sections is on the list.
2. Run the full test suite and keep the result.
3. Start the application and call both endpoints as the submission instructions describe, the update
   with and without a date. Confirm that the OpenAPI document lists exactly two operations.
4. Give each requirement a verdict (met, partly met, missing) with evidence: a file and line, a test
   name, or a response. Done when every requirement has one.

Report a table, gaps first. Fix gaps only when the user asks.
