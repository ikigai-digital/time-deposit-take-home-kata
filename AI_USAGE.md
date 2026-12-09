# AI usage

## Claude Code

Claude Opus 5.5 (`claude-opus-5-5`) worked as a single agent in Claude Code. The configuration also defines
a separate reviewer for completed changes.

- **Analysis, project setup and plan:** analysed the starter, probed the calculator's edge cases, added the
  Claude Code files and wrote the implementation plan.
- **Dependency update:** created this file, updated JUnit, AssertJ, Surefire and the compiler plugin to their
  latest stable versions, and ran the tests before and after.
- **Usage log upkeep:** recorded the work and token counts in this file.
- **Interest policies (plan step 3):** moved the plan rules into `InterestPolicy` implementations, added
  extension tests and compared the results with the original calculator.
- **Dependabot:** added weekly update checks for Maven and Docker Compose.
- **CI workflow:** added a GitHub Actions workflow that builds and tests the project, and Dependabot checks
  for the actions it uses.

Token counts come from the Claude Code session log, as of 2026-12-09 00:21 UTC.

| Scope | Requests | Input tokens | Cached input tokens (included in input) | Output tokens | Total tokens |
|-------|---------:|-------------:|----------------------------------------:|--------------:|-------------:|
| Analysis, project setup and plan | 18 | 1,877,839 | 1,805,096 | 19,621 | 1,897,460 |
| Dependency update | 6 | 792,433 | 771,999 | 3,864 | 796,297 |
| Usage log upkeep | 7 | 1,038,451 | 1,029,765 | 5,683 | 1,044,134 |
| Interest policies (plan step 3) | 6 | 980,097 | 964,584 | 8,261 | 988,358 |
| Dependabot | 5 | 875,881 | 867,772 | 3,507 | 879,388 |
| CI workflow | 3 | 541,404 | 537,537 | 2,727 | 544,131 |
| **Claude Opus 5.5 total** | **45** | **6,106,105** | **5,976,753** | **43,663** | **6,149,768** |

Cached input is mostly the same conversation context, read again on each model request.

## Codex review

OpenAI GPT-6.1 Sol (`gpt-6.1-sol`) ran the initial repository review in Codex as a single agent.
The figures in the Codex sections use normalized usage units. The review was completed on 2026-12-09
in Europe/Warsaw.

| Scope | Input units | Cached input units (included in input) | Output units | Total units |
|-------|------------:|--------------------------------------:|-------------:|------------:|
| Final response request | 17,897 | 13,504 | 474 | 18,372 |
| Full review turn | 117,795 | 96,320 | 2,033 | 119,829 |

The final response request used 374 units for visible text and 100 for reasoning.

## Codex preparation and implementation

OpenAI GPT-6.2 Sol (`gpt-6.2-sol`) worked as a single Codex agent to update the plan and prepare the
implementation baseline. It reviewed the storage behaviour, documented assumptions, added the
calculator regression tests and ran them with Maven. For step 4, it added the Spring Boot skeleton,
the Maven Wrapper and PostgreSQL in Docker Compose, then verified the build and both startup paths.

Usage for the three completed project work turns in normalized units.

| Scope | Input units | Cached input units (included in input) | Output units | Total units |
|-------|------------:|--------------------------------------:|-------------:|------------:|
| Plan update | 173,336 | 151,616 | 1,067 | 174,404 |
| Before implementation | 474,253 | 463,360 | 3,985 | 478,238 |
| Application skeleton (plan step 4) | 1,214,356 | 1,198,208 | 3,914 | 1,218,270 |
| **GPT-6.2 Sol total** | **1,861,946** | **1,813,184** | **8,966** | **1,870,912** |

The final responses for the plan update, preparation and application skeleton used 96, 209 and 96
output units, respectively. The total for the documented Codex work through step 4 was 1,990,741
units, including the initial review by GPT-6.1 Sol.

## Cost

The session logs provide token counts. The subscription cost and any per-task charges were
unavailable when this entry was written.
