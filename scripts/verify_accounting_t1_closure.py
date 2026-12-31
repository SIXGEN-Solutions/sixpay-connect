#!/usr/bin/env python3

from pathlib import Path
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]

# Historical T1.7 closure baseline.
# This revision remains an ancestry requirement,
# not the authoritative revision of the current repository.
BASE = "28b00d72c05d3b5cebc184d26d08486ba92925c5"


def fail(message):
    print("ACCOUNTING_T1 CLOSURE GATE FAILED")
    print(" - " + message)
    sys.exit(1)


def read(path):
    p = ROOT / path

    if not p.is_file():
        fail(f"required file is missing: {path}")

    return p.read_text(encoding="utf-8")


def run_git(*args):
    try:
        return subprocess.run(
            ["git", *args],
            cwd=ROOT,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
        )
    except OSError as exc:
        fail(f"Git execution failed: {exc}")


def require_ancestor(ancestor, descendant, message):
    result = run_git(
        "merge-base",
        "--is-ancestor",
        ancestor,
        descendant,
    )

    if result.returncode == 1:
        fail(message)

    if result.returncode != 0:
        fail(
            f"Git ancestry verification failed for "
            f"{ancestor} -> {descendant}: "
            f"{result.stderr.strip()}"
        )


def main():

    # ==============================================================
    # 1. Required Accounting T1 assets
    # ==============================================================

    required = [
        "documentation/runbooks/accounting/ACCOUNTING_TFJ_RECONCILIATION.md",
        "documentation/ai/accounting/ACCOUNTING_T1_AI_CONTEXT.md",
        "backend/accounting/src/main/java/com/sixpay/accounting/infrastructure/tfj/observability/AccountingTfjMetrics.java",
        "backend/accounting/src/main/java/com/sixpay/accounting/infrastructure/tfj/observability/AccountingTfjObservabilityAspect.java",
        "backend/accounting/src/test/java/com/sixpay/accounting/application/service/TfjFinalityPublicationServiceTest.java",
        "backend/tests/src/test/java/com/sixpay/tests/assembled/AccountingT1TfjClosureIT.java",
    ]

    for path in required:
        read(path)

    # ==============================================================
    # 2. Contract registry
    # ==============================================================

    registry = read(
        "documentation/contracts/CONTRACT_REGISTRY.yaml"
    )

    for contract in (
        "amplitude-accounting-entries-api-v1",
        "amplitude-end-of-day-confirmation-api-v1",
        "tresorpay-payment-status-query-api-v1",
    ):
        if f'id: "{contract}"' not in registry:
            fail(
                f"required Accounting contract missing "
                f"from registry: {contract}"
            )

    # ==============================================================
    # 3. Accounting AI context
    # ==============================================================

    ai = read(
        "documentation/ai/accounting/ACCOUNTING_T1_AI_CONTEXT.md"
    )

    forbidden_ai = [
        "## TO_DEFINE / DEFERRED",
        "Accounting candidate persistence schema for T1.2",
        "physical Core Banking T1 contract is still undefined",
    ]

    for value in forbidden_ai:
        if value in ai:
            fail(
                f"stale Accounting AI context remains: {value}"
            )

    required_ai = [
        "amplitude-accounting-entries-api-v1.yaml",
        "amplitude-end-of-day-confirmation-api-v1.yaml",
        "sixpay.accounting.tfj.finality.pending",
        "IMPLEMENTED_PENDING_FINAL_VALIDATION",
        "ACTIVE_MVP",
        "eligible for provider-adapter generation",
        "POST /oauth2/token",
        "GET /api/v1/payments/{reference}/status",
    ]

    for value in required_ai:
        if value not in ai:
            fail(
                f"final Accounting AI context missing: {value}"
            )

    # ==============================================================
    # 4. TFJ observability
    # ==============================================================

    metrics = read(
        "backend/accounting/src/main/java/com/sixpay/accounting/"
        "infrastructure/tfj/observability/AccountingTfjMetrics.java"
    )

    for metric in (
        "sixpay.accounting.tfj.ingestion",
        "sixpay.accounting.tfj.conflicts",
        "sixpay.accounting.tfj.finality.publication",
        "sixpay.accounting.tfj.finality.pending",
    ):
        if metric not in metrics:
            fail(f"TFJ metric missing: {metric}")

    if (
        '.tag("payment' in metrics
        or '.tag("confirmation' in metrics
    ):
        fail(
            "high-cardinality Payment/confirmation "
            "metric tag introduced"
        )

    # ==============================================================
    # 5. Master Engineering Prompt
    # ==============================================================

    prompt = read("MASTER_ENGINEERING_PROMPT.md")

    source_revisions = re.findall(
        r"(?m)^\|[ \t]*Commit source[ \t]*"
        r"\|[ \t]*`([0-9a-f]{40})`[ \t]*"
        r"\|[ \t]*$",
        prompt,
    )

    if len(source_revisions) != 1:
        fail(
            "Master Prompt must declare exactly "
            "one valid source revision"
        )

    prompt_source = source_revisions[0]

    if (
        "PENDING`, `UNMATCHED` et `AMBIGUOUS` "
        "restent non finaux"
        not in prompt
    ):
        fail(
            "Master Prompt is missing "
            "the durable TFJ finality rule"
        )

    # ==============================================================
    # 6. TFJ operational runbook
    # ==============================================================

    runbook = read(
        "documentation/runbooks/accounting/"
        "ACCOUNTING_TFJ_RECONCILIATION.md"
    )

    for value in (
        "UNMATCHED",
        "AMBIGUOUS",
        "Identical replay",
        "Conflicting replay",
        "finalityPublishedAt",
        "No public or internal HTTP recovery endpoint",
    ):
        if value not in runbook:
            fail(
                f"TFJ runbook missing operational case: {value}"
            )

    # ==============================================================
    # 7. Git revision and ancestry governance
    # ==============================================================

    head_result = run_git("rev-parse", "HEAD")

    if head_result.returncode != 0:
        fail("Git HEAD cannot be observed")

    head = head_result.stdout.strip()

    if not re.fullmatch(r"[0-9a-f]{40}", head):
        fail("Git HEAD is not a valid commit SHA")

    # Preserve the historical T1.7 closure baseline.
    require_ancestor(
        BASE,
        head,
        "T1.7 source revision is not an ancestor of HEAD",
    )

    # The Master Prompt may evolve after T1.7,
    # provided its source preserves the historical baseline.
    require_ancestor(
        BASE,
        prompt_source,
        "Master Prompt source revision does not "
        "descend from T1.7 base",
    )

    # The declared Master Prompt source must belong
    # to the currently checked-out repository history.
    require_ancestor(
        prompt_source,
        head,
        "Master Prompt source revision is not an ancestor of HEAD",
    )

    # ==============================================================
    # 8. Final validation result
    # ==============================================================

    print()
    print("=" * 78)
    print("ACCOUNTING_T1 CLOSURE GATE PASSED")
    print("=" * 78)
    print()

    print("Revision evidence:")
    print(f" - Historical T1.7 base:    {BASE}")
    print(f" - Master Prompt source:    {prompt_source}")
    print(f" - Observed Git HEAD:       {head}")
    print()

    print("Validated:")
    print(" - TFJ observability assets: present")
    print(" - TFJ runbook: present")
    print(" - Accounting AI context: consolidated")
    print(" - Master Prompt source revision: valid")
    print(" - Historical T1.7 baseline ancestry: verified")
    print(" - Master Prompt source ancestry: verified")
    print(" - Master Prompt TFJ finality rules: synchronized")
    print(" - T1.1 TRESOR PAY contract activation: synchronized")
    print(
        " - Dynamic Maven/baseline/clean-room "
        "validation remains separate evidence"
    )


if __name__ == "__main__":
    main()