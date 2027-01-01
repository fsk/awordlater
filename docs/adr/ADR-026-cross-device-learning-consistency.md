# ADR-026 Cross-device learning consistency

Status: APPROVED

## Context

Learning state belongs to the account, not to a device. Multiple registered devices may practice at once.

## Decision

Selection, cycle progress, learned state, and assessments are account-scoped and serialized with the existing account lock. Device authorization remains required. A revoked device cannot continue learning operations. Offline synchronization is out of scope.

## Consequences

Device A and device B share one random cycle. An assessment applied on one device cannot be applied again from another device.
