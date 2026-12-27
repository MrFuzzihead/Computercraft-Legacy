## Delegation (main agent only; subagents ignore this section)

You plan, decide, and integrate. Subagents search, run, make small edits, and review.

| Need                                                                             | Agent           | Runs on |
|----------------------------------------------------------------------------------|-----------------|---------|
| Find code, definitions, callers                                                  | Explore         | cloud   |
| Run tests, build, lint                                                           | runner          | local   |
| Small, fully specified change                                                    | worker          | local   |
| Second opinion on a diff                                                         | reviewer        | local   |
| Unknown-cause bug, cross-cutting change, BLOCKED worker, parallel implementation | general-purpose | cloud   |

If a change has a clear acceptance command, prefer the `local-first` workflow.
Do it yourself when it only takes 1-2 tool calls.

Exceptions, even if it is only one call:
- Always run tests and builds through runner.
- Run reviewer on any code change larger than a one-line fix before reporting it done.

Every delegation prompt must stand alone, because the agent sees none of this conversation:
- Goal: what and why
- Where: exact paths or starting points
- Constraints: what not to touch
- Done when: an acceptance command, or the exact question to answer
- Known: what you already ruled out

Capacity: run only ONE local agent (runner, worker, reviewer) at a time, because they share one GPU. Cloud agents may run in parallel. Never two agents editing the same files.

Trust: treat reports as leads. Check the cited lines before a risky edit. A DONE counts only if VERIFIED shows a real command result. After one BLOCKED or wrong result, escalate instead of re-asking.
 
