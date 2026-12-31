# Payment Module

## Purpose

Payment owns payment business behavior, state transitions, idempotency, audit,
financial execution orchestration and Outbox boundaries.

## Responsibilities

- validate and durably persist payment commands;
- coordinate banking customer/account/KYC verification;
- orchestrate bank-owned confirmation challenges;
- enforce Payment authorization and state invariants;
- build immutable financial-event snapshots;
- submit approved Payment events to Core Banking through Payment-owned adapters;
- recover uncertain external outcomes through authoritative lookup;
- persist Payment state, audit and Outbox atomically.

## Current Payment flow

```text
TRESOR PAY payment request
-> durable Payment persistence
-> Customer Verification / Core Banking
-> verified banking evidence
-> bank-owned confirmation challenge
-> OTP verification
-> AUTHORIZATION_CHECKING
-> Payment-owned authorization checks
-> immutable financial snapshot finalization
-> Core Banking Payment Event execution
-> authoritative recovery when outcome is uncertain
-> post-execution lifecycle / Accounting handoff
```

OTP verification proves customer confirmation only. Financial availability and
atomic debit/credit execution are decided by Core Banking at execution time.

## Payment confirmation ownership

SIXPAY may persist the bank `challengeReference` and normalized status but never
the OTP value. Create, verify, replacement and internal revoke orchestration are
idempotent and uncertain outcomes are recovered authoritatively.

Public confirmation surface:

```text
POST /v1/payments/{paymentReference}/confirmation-challenge
GET  /api/v1/payments/{paymentReference}/confirmation-challenge
POST /api/v1/payments/{paymentReference}/confirmation-challenge/verify
POST /api/v1/payments/{paymentReference}/confirmation-challenge/resend
```

## Customer boundary

Customer Verification remains a Customer capability consumed through reviewed
application/port surfaces. `CustomerSubscription` remains owned by `customer`.

## API

Payment query endpoints are under `/internal/api/v1/payments`. Reporting owns
Payment audit timeline and export APIs.

## Financial execution boundary

Payment owns immutable reduced financial-event and financial-entry snapshots.
Only finalized snapshots cross the execution boundary.

The Payment-owned Core Banking adapter maps those snapshots to the approved
Payment Event contract and submits them through the configured client. Unknown
transport outcomes are recovered through authoritative lookup before retry.

## Boundaries

- Integration owns provider-neutral transport only.
- Provider payloads/mappings remain in the owning domain.
- Customer owns customer verification and CustomerSubscription.
- Accounting owns T+1 accounting and reconciliation.
- Reporting owns immutable Payment audit queries and exports.
- Bootstrap contains no Payment business logic.

## Validation

```bash
mvn -pl payment -am test
mvn -pl payment -am clean verify
mvn -pl payment -am -Pfull-tests clean verify
```

## Persistence ownership

| Table | Purpose |
|---|---|
| `payments` | Payment aggregate and lifecycle |
| `payment_audit` | Immutable Payment audit |
| `payment_outbox_events` | Payment integration events |
| `payment_idempotency` | Idempotency and recovery state |
| `payment_observed_customer_link` | ObservedCustomer link |
| `payment_financial_event_snapshots` | Immutable financial-event snapshot |
| `payment_financial_entry_snapshots` | Immutable financial-entry facts |

## Database baseline

Current Flyway baseline:

```text
V300__payment_baseline.sql
```

## Financial parameter resolution (FES-1)

Payment resolves an immutable, in-memory financial context through its existing
`PaymentConfigurationParameterPort`. The Administration-owned general parameter
store, its history and its in-process Bootstrap bridge remain unchanged.

The resolver is used during financial preparation before OTP authorization.
It neither authorizes nor posts payments. The existing lifecycle then freezes
the resolved context in the v2 snapshot; T0 and T1 consume that snapshot.
Individual parameter reads are not a transactional/versioned catalog read.

### General parameter catalog

Scope: `FIN.<institution>.<ISO currency>`. Operation code is the existing
1–3 character code (uppercase alphanumeric for the financial catalog).
The full key may not exceed 64 characters. No default institution, currency,
fee, account or implicit fallback is provided. Example scope:
`FIN.BANK_CM.XAF`; actual values must be approved and entered by Administration.

| Key suffix (after scope) | Value |
|---|---|
| `.OP.<operation>.COMMISSION_MODE` | `NONE`, `FIXED`, `PERCENT` |
| `.OP.<operation>.COMMISSION_VALUE` | Positive decimal; fixed amount or percent (max 100) |
| `.OP.<operation>.TAX_RATE` | Decimal percent 0–100; applied to rounded commission |
| `.COMMISSION_ACCOUNT` | Full `age-ncp-clc` credit account for a positive commission |
| `.TAX_ACCOUNT` | Full `age-ncp-clc` credit account for a positive tax |
| `.LIAISON_ACCOUNT` | Shared liaison NCP (digits only, preserve leading zeros); required only for cross-agency allocations |
| `.BANK_DEV` | Explicit native bank currency code for the existing lookup adapter; XAF uses 001 in the current Regional deployment |

For `NONE`, fee value/rate and fee accounts are not read. Otherwise value
and tax rate are required, including explicit tax rate zero for no tax.
Zero rounded allocations do not resolve a destination or liaison. For each
positive allocation the source is the debtor; the destination is CUT,
commission account or tax account respectively. Same-agency allocations have
no liaison and do not read `.LIAISON_ACCOUNT`. Cross-agency allocations use
the one scoped NCP with the debtor and destination agencies respectively.
The bank must return SUCCESS and the exact agency, NCP, native currency and
valid CLC. The bank supplies the actual key for each agency; it is never guessed.
Each required liaison agency is resolved once per financial preparation.
The former per-flow/per-agency liaison keys are no longer read or used as
fallbacks. Existing persisted snapshots are not regenerated.

Money is ISO 4217; percentage values use decimal arithmetic, and commission
then tax are rounded HALF_UP at the currency minor-unit scale. Total equals
principal + commission + tax. No exchange or cross-currency posting is
provided. Non-XAF scopes can be resolved, but actual non-XAF execution is not
supported by the existing T0 mapper (currently hardcodes DEV 001).

### Bank verification boundary

The Payment-owned adapter uses the existing `TreasuryAccountLookupClient`
and native DTO for read-only `GET /api/v1/getaccountinfo/{branchid}/{accountnumber}`
under the existing banking TLS/security configuration and correlation ID.
It is bound at construction to its verified institution route; it rejects a
different institution. It reads the explicit native currency code and checks every distinct debtor,
CUT and fee reference for SUCCESS, exact age/ncp/clc and DEV. Liaison lookup
instead resolves the CLC from a confirmed age/ncp/DEV response. The live
composition retains its XAF/001 qualification guard. Missing, contradictory
or mismatched responses and transport failures cannot yield a resolved result.
It does not infer account eligibility from undocumented bank fields or replace
existing authorization checks. No new endpoint, contract generation, schema,
IAM rule, bank routing or configuration property is introduced. The new
general parameter replaces the former liaison catalog keys.
Do not log account references or the resolved context.

### FES-1 focused qualification

From `backend`:

```bash
mvn -pl payment -am -Dtest=PaymentFinancialParameterResolutionServiceTest,FinancialAccountVerificationAdapterTest -Dsurefire.failIfNoSpecifiedTests=false test
```

The tests use synthetic account references and no bank or database.

## Financial snapshot generation (FES-2)

The in-memory `PaymentFinancialSnapshotGenerationService` consumes the resolved
FES-1 context and independently supplied Payment facts (identity, institution,
operation, principal, verified debtor and resolved CUT). Mismatches fail closed.
No tariff is reread or recalculated. The service freezes the existing
`PaymentFinancialEventSnapshot` using internal version `v2`, and returns the
immutable FES-1 context alongside it for in-memory provenance. It is deliberately
not a Spring-managed live payment workflow component.

### Ordered entries and totals

- Entry 1: one customer debit for principal + commission + tax (TTC).
- For each positive allocation, in order principal, commission, tax:
  - same agency: credit its destination;
  - different agencies: credit the source agency liaison, debit the
    destination agency liaison, credit the actual destination, all for the
    allocation amount.
- Preserve leading zeroes, distinct entry identities and contiguous sequence.
  Shared liaison accounts are permitted; different flows are not merged.
- The snapshot requested amount remains the principal, not the TTC.
  TTC is the first entry amount; ledger debit and credit totals may be larger
  due to liaison entries. Each participating agency and the entire event balance.

With one positive allocation, the count is 2 or 4. With two positive allocations
it is 3, 5 or 7. With three positive allocations it is 4, 6, 8 or 10.
The governing formula is 1 + positive allocations + 2 × inter-agency allocations.
No bank-native currency, nature, event amount convention, number or date is
invented: the provider mapping must establish those facts in FES-3.

The existing aggregate validates the v2 layout when finalizing or reconstituting
a finalized v2 event. It rejects inconsistent principal/CUT, incomplete liaison,
duplicate/non-contiguous sequence, cross-currency or unbalanced entries.
Existing v1 finalization and reconstitution behavior is unchanged. Snapshot
generation itself does not implement durable idempotency: generating again
allocates fresh identifiers. Never submit or persist a generated v2 snapshot
through the existing v1 workflow.

### Qualification and activation boundary

The existing T0 mapper, T1 contracts, persistence adapters, Payment lifecycle,
funds control and OTP remain unchanged. The current bank contracts still
describe two entries; this internal representation does not authorize messages
outside those contracts. FES-3/FES-4 must resolve provider compatibility; FES-5
must preserve the exact financial context and snapshot through persistence,
idempotent recovery and authorization binding. Parameter changes and TTC
authorization must be handled before any live activation. No runtime posting
or storage of v2 is enabled by this lot.

From `backend`:

```bash
mvn -pl payment -am -Dtest=PaymentFinancialSnapshotGenerationServiceTest,PaymentFinancialEventSnapshotTest,PaymentFinancialEntrySnapshotTest,PaymentFoundationArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false test
```

## T0 multi-entry mapping preparation (FES-3)

The live v1 path remains unchanged for legacy snapshots and rejects v2 even if
it contains only two entries. The dedicated, non-wired `toV2Request` maps a
finalized v2 snapshot to the existing four-field envelope: one BKEVE with
customer debit TTC (first entry) and CUT credit principal (requested amount).
It never sums intermediary liaison debits or sends BKMVTI entries at T0.
The approved mapping evidence currently covers XAF / DEV 001 and VIRPAY only;
all other combinations fail closed. Operation and technical user must agree
with the frozen snapshot. Native fee/tax aliases and bank-owned event number
and dates are not populated. Cross-agency/unequal balance effects and any native
fee/tax mapping still require bank qualification before activation.

The v2 logical fingerprint binds the institution, reference, principal, frozen
request context and all ordered ledger legs. It preserves the existing evidence
encoding and the existing v1 canonicalization. Bank outcome fields and technical
identifiers/timestamps are excluded. Provider facts not yet frozen (such as DEV
and nature) must be durably bound before live activation.

The candidate confirmation binding uses the actual customer TTC and validates
the Payment identity, verified principal and debtor account. This is not a
change to live OTP, funds control, persistence or posting reservation: the
existing workflow is not yet authorized to use it. The exact v2 snapshot and
TTC must be durably bound to the challenge and instruction in FES-5. No
contract, migration, remote posting or T1 behavior is changed here.

From `backend`:

```bash
mvn -pl payment -am -Dtest=AmplitudePaymentEventMapperTest,FinancialSnapshotV2FingerprintTest,PaymentT05SnapshotSafetyTest,PaymentFoundationArchitectureTest -Dsurefire.failIfNoSpecifiedTests=false test
```
