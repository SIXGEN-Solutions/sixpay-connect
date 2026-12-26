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

The resolver is deliberately not wired into the live payment flow in FES-1.
It neither authorizes nor posts payments, persists snapshots or alters OTP.
FES-2 and subsequent lots must freeze the context and integrate it into the
approved payment lifecycle before activation. Individual parameter reads are
not a transactional/versioned catalog read; activation must address concurrent
parameter changes and the binding of the TTC amount to customer authorization.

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
| `.L.<flow>.<agency>.S` | Full source-agency liaison credit reference |
| `.L.<flow>.<agency>.D` | Full destination-agency liaison debit reference |
| `.BANK_DEV` | Explicit native bank currency code for the existing lookup adapter; XAF uses 001 in the current Regional deployment |

Flows: `P` principal, `C` commission, `T` tax. For `NONE`, fee
value/rate and fee accounts are not read. Otherwise value and tax rate are
required, including explicit tax rate zero for no tax. Zero rounded allocations
do not resolve a destination or liaison. For each positive allocation the
source is the debtor; the destination is CUT, commission account or tax
account respectively. Same-agency allocations have no liaison. Cross-agency
allocations require both liaison references, each in its own agency. The NCP
and key may be identical across agencies, but must be explicitly configured
and confirmed; leading zeros are kept. Neither key nor full account is derived
by guessing.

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
different institution. It reads the explicit native currency code once for
the complete account set and checks every distinct debtor, CUT, fee and
liaison account for SUCCESS, exact age/ncp/clc and DEV. Missing, contradictory
or mismatched responses and transport failures cannot yield a resolved result.
It does not infer account eligibility from undocumented bank fields or replace
existing authorization checks. No new endpoint, contract generation, schema,
IAM rule, bank routing or configuration property is introduced. Construction
and live invocation remain deferred until the lifecycle integration is approved.
Do not log account references or the resolved context.

### FES-1 focused qualification

From `backend`:

```bash
mvn -pl payment -am -Dtest=PaymentFinancialParameterResolutionServiceTest,FinancialAccountVerificationAdapterTest -Dsurefire.failIfNoSpecifiedTests=false test
```

The tests use synthetic account references and no bank or database.
