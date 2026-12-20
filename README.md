# payments-ledger
A double-entry payments ledger API in Java, with atomic transfers, idempotency keys, and concurrency-safe balances.
# Payments Ledger API

A double-entry payments ledger API built with Java 21, with atomic transactions, idempotency keys and overdraft protection.

## Why I built this
I wanted to understand how payment companies make sure money is never created or lost, even under retries and concurrent requests. I also wanted to learn how to implement APIs and better develop my understanding of git and github.

## Features
- **Double-entry bookkeeping:** every transaction's entries sum to 0, so money can only ever be moved, and neither created nor destroyed.
- **Deposits, withdrawals, transfers and refunds** through a `PaymentService`.
- Create accounts and check balances
- Transfer money between accounts using double-entry bookkeeping
- Idempotent transfers via an `Idempotency-Key` header, so retries never double-charge. Reusing the same key for a different request is rejected so no conflicts arise.
- Overdraft protection: Customer account balances cannot go below 0.
- Amounts stored as integer minor units (pennies) to avoid floating-point errors
- Intentionally excluded a balance field in Account to limit potential scams from anyone able to change an account field.
- **Reversal, not edits:** entries are append-only; so mistakes are corrected by posting a inverse transaction.
- **Historical Balances:** Can get the balance of an account at a certain date.
- **Account status:** accounts can be frozen or closed; non-active accounts can't send or receive money, but their history stays readable." Also add a design decision: status is enforced in the ledger, and status changes are separate methods so illegal moves like reopening can't be expressed.

## Planned API
| Method | Endpoint | Description |
|---|---|---|
| POST | /accounts | Create an account |
| GET | /accounts/{id} | Get balance |
| POST | /deposits | Deposit into an account |
| POST | /withdrawals | Withdraw from an account |
| POST | /transfers | Move money between customer accounts |
| POST | /transactions/{id}/refund | Refund a transfer |
| GET | /accounts/{id}/entries | Transaction history |

## Design decisions
- **Double-entry:** every transfer writes a debit and a credit that sum to zero.
- **Atomicity:** each transfer runs in a single database transaction.
- **Balances are calculated:** Prevents scams from people changing an accounts balance, only through entries can balances be seen or changed.
- **Account types follow accounting conventions.** Customer accounts are `LIABILITY` (money the business owes them); the bank's cash is an `ASSET`. Balances are shown with their natural sign via `AccountType.toNormalBalance`.
- **Transaction types are an enum stored by the ledger.** A generic metadata map would be more flexible, but an enum is type-checked and makes statements and reports simple. Helps prevent invalid transactions.
- **Refunds use an allow-list.** Only `TRANSFER` transactions can be refunded, so new transaction types are non-refundable by default.
- **Idempotency is enforced in the ledger.** It stores the original request for each key: same key + same request returns the original; same key + different request throws `IdempotencyConflictException`.
- **Concurrency:** `InMemoryLedger`'s public methods are `synchronized`, so each operation (validate, check funds, post) runs as one indivisible step. A database implementation would use database transactions and row locks instead.

## Status
The core ledger and payment service are built and tested (62 JUnit tests).
The HTTP API is the next milestone; the endpoints below are planned.

## Running locally
```
(fill in once built, e.g. ./mvnw spring-boot:run or docker compose up)
```

## Testing
The tests were written before each feature. They cover:
- **Ledger:** balances, multi-entry transactions, unbalanced and single-entry rejection, overdrafts, idempotent retries and key conflicts, reversals (including no double refunds), and balances and entries over time.
- **Payment service:** deposits, withdrawals, transfers and refunds, plus validation of amounts, currencies, account types and idempotency keys.
- All tests require java 21, the Gradle wrapper is included.
- All tests pass.

## What I'd add next
- Multi-currency support
- Authentication