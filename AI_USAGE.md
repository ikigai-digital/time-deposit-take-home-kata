# AI-Assisted Development

## Agent setup

Two complementary AI-assisted workflows were used throughout this assignment:

* ChatGPT — GPT-6.2: used as a technical sounding board to challenge and validate my architectural proposals, evaluate trade-offs, refine the implementation plan, review the code and interpret performance metrics.
* Codex — GPT-6: implementation, test execution, refactoring and infrastructure configuration within the local Kotlin workspace.

Codex also used TokenSave for codebase navigation and context optimization.

## Development methodology

I independently analysed the requirements and developed an initial architectural approach. As I did not initially have access to my development environment, I used my mobile device to continue the planning process, using ChatGPT as a technical sounding board to challenge my reasoning, explore alternatives, identify potential gaps and refine my proposed solution.

The resulting architectural decisions and implementation strategy were consolidated into DESIGN.md, which subsequently served as the implementation plan for Codex.

The document was created before the implementation and included architectural decisions, component responsibilities, repository contracts, transaction boundaries, concurrency guarantees, failure recovery strategies and a comprehensive specification of test scenarios.

The development workflow followed a design-first and test-driven approach:

1. Analyse the requirements and identify ambiguities.
2. Establish and document business assumptions.
3. Evaluate architectural alternatives and their trade-offs.
4. Produce a detailed implementation plan.
5. Define characterization, unit and integration test scenarios before implementing the solution.
6. Use Codex to implement the solution against the design and test specifications.
7. Review the resulting implementation through a separate ChatGPT session.
8. Refactor unnecessary complexity while preserving architectural boundaries and functional guarantees.
9. Instrument the application, analyse runtime metrics and address measured performance bottlenecks.
10. Validate the final implementation and consolidate the documentation.

The initial design and test specifications were committed before the production implementation.

## Review and decision-making

AI-generated recommendations and implementation changes were reviewed throughout the exercise. Architectural decisions were *not* delegated to an agent.

Examples include:

* Defining monthly interest payment semantics, chronological catch-up and historical balance reconstruction to ensure financial correctness.
* Establishing monthly idempotency guarantees to prevent duplicate interest payments.
* Selecting asynchronous, persistent job processing over synchronous execution to support scalability and recoverability.
* Designing the concurrency model, combining short-lived pessimistic locks for work acquisition with optimistic locking for financial consistency.
* Introducing persistent claims, leases and fencing tokens to ensure safe work distribution and recovery from worker failures.
* Selecting individual transaction boundaries per deposit and financial period to guarantee atomicity and isolate failures.
* Defining retry policies, failure classification and explicit recovery mechanisms.
* Designing a comprehensive test strategy to validate business rules, financial consistency, concurrency and failure recovery before implementation.
* Using runtime instrumentation to identify and resolve a measurable performance bottleneck rather than relying on speculative optimization.

I retained responsibility for architectural decisions, business assumptions, prioritization, acceptance of implementation changes and final submission.

## Models and tools

Tool	Model	Primary responsibility
ChatGPT	GPT-6.2	Planning, design
Codex	GPT-6	Implementation, testing and refactoring
TokenSave	N/A	Codebase navigation and context optimization

## Usage and cost

The assignment was completed using an existing ChatGPT Plus subscription, with an approximate subscription cost of €23 per month.

Exact per-assignment token consumption, credit usage and attributable monetary cost were not measured.

TokenSave reported an estimated saving of approximately 25,553 context tokens during implementation-related codebase lookups. This represents an estimate of retrieved context savings, not the total model token consumption or actual monetary savings.