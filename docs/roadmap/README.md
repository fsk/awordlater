# Implementation roadmap

Phase 7.1 produced this documentation. Phase 7.2 corrected review findings. Phase 8.1 produced the subscription design. Do not start a later phase until its entry criteria are met. Do not implement multiple future phases in one change unless an approved plan says so.

| Phase | Document | Depends on |
|---|---|---|
| 8 | [phase-08-membership.md](phase-08-membership.md) | Phase 7.2 docs and Phase 8.1 design |
| 9 | [phase-09-devices.md](phase-09-devices.md) | Phase 8 entitlements |
| 10 | [phase-10-vocabulary.md](phase-10-vocabulary.md) | Phase 8 language-pair limits |
| 11 | [phase-11-ai-assistant.md](phase-11-ai-assistant.md) | Phase 8 Premium, Phase 10 language model |
| 12 | [phase-12-learning.md](phase-12-learning.md) | Phase 10 vocabulary |
| 13 | [phase-13-challenge.md](phase-13-challenge.md) | Phase 12 questions and eligibility |
| 14 | [phase-14-notifications.md](phase-14-notifications.md) | Phase 9 devices, Phase 12 selection, Phase 13 answers |
| 15 | [phase-15-offline.md](phase-15-offline.md) | Phase 8 offline windows, Phase 9 devices, Phase 12/13 learning |
| 16 | [phase-16-app-restrictions.md](phase-16-app-restrictions.md) | Phase 13 challenge, native prototype |

## Cross-phase dependencies and conflicts

- Phase 8 must preserve `GET /v1/me.premium`. Existing test Premium flags are not preserved (MEM-009).
- Phase 9 device limits interact with Phase 8 downgrade and Phase 15 offline revocation delay.
- Phase 10 language-pair downgrade interacts with Phase 8 Premium expiry and Phase 13 challenge eligibility.
- Phase 11 AI quota is independent of Phase 10 word-addition quota.
- Phase 13 challenge must remain completable in-app even when Phase 14 Free notification quota is exhausted (CHL-010).
- Phase 14 must reconcile current `plans` / `plan_events` (OD-009) and must not charge quota per device (DEV-008).
- Phase 15 must not silently discard offline answers after Premium expiry (OFF-005).
- Phase 16 cannot start enforcement until native feasibility is validated (RST-008).
- Empty error bodies conflict with duplicate-word payloads (OD-004); resolve before Phase 10 API work.
- `AGENTS.md` currently preserves existing quotas and plan replay; update that instruction only when an approved phase changes the contract.

Product specs: [../product/README.md](../product/README.md).
