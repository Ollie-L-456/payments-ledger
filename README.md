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

## API

Amounts are integers in minor units (pence): `10000` is £100.00.
Every request that moves money must include an `Idempotency-Key` header; retrying with the same key and body returns the original transaction instead of moving money twice.

### Accounts
| Method | Endpoint | Body | Success | Description |
|---|---|---|---|---|
| POST | `/accounts` | `{"name", "currency"}` | 201 | Create a customer account |
| GET | `/accounts/{id}` | – | 200 | Account details and balance |
| GET | `/accounts/{id}/entries?from=&to=` | – | 200 | Account history; `from`/`to` are optional ISO-8601 times |
| POST | `/accounts/{id}/freeze` | – | 200 | Stop money moving in or out |
| POST | `/accounts/{id}/unfreeze` | – | 200 | Make a frozen account active again |
| POST | `/accounts/{id}/close` | – | 200 | Permanently close an account with a zero balance |

### Payments (require `Idempotency-Key`)
| Method | Endpoint | Body | Success | Description |
|---|---|---|---|---|
| POST | `/deposits` | `{"accountId", "amount", "currency", "description"}` | 201 | Money in from outside |
| POST | `/withdrawals` | `{"accountId", "amount", "currency", "description"}` | 201 | Money out to outside |
| POST | `/transfers` | `{"senderAccountId", "receiverAccountId", "amount", "currency", "description"}` | 201 | Customer to customer; the receiver pays the fee |

### Transactions
| Method | Endpoint | Body | Success | Description |
|---|---|---|---|---|
| GET | `/transactions/{id}` | – | 200 | A transaction and its entries |
| POST | `/transactions/{id}/refund` | – | 201 | Fully reverse a transfer, including its fee (requires `Idempotency-Key`) |
| POST | `/transactions/{id}/partial-refund` | `{"amount", "currency"}` | 201 | Refund part of a transfer; the fee is kept (requires `Idempotency-Key`) |

### Errors
Errors use the standard [Problem Details](https://www.rfc-editor.org/rfc/rfc9457) format:
```json
{"title": "Not found", "status": 404, "detail": "Cannot find Account: 0000..."}
```

| Status | Meaning | Examples |
|---|---|---|
| 400 | The request is invalid | Negative amount, wrong currency, missing `Idempotency-Key`, closing an account with money in it |
| 404 | It doesn't exist | Unknown account or transaction |
| 409 | Idempotency key conflict | The key was already used for a different request |
| 422 | Valid, but refused by the current state | Insufficient funds, frozen or closed account |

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
The core ledger and payment service are built and tested (124 JUnit tests).
The HTTP API is complete 
The database-backed ledger is complete.
Test count: 141 (124 unit tests plus 17 API tests).

## Running locally
./gradlew bootRun

## Testing
The tests were written before each feature. They cover:
- **Ledger:** balances, multi-entry transactions, unbalanced and single-entry rejection, overdrafts, idempotent retries and key conflicts, reversals (including no double refunds), and balances and entries over time.
- **Payment service:** deposits, withdrawals, transfers and refunds, plus validation of amounts, currencies, account types and idempotency keys.
- All tests require java 21, the Gradle wrapper is included.
- All tests pass.

## What I'd add next
- Multi-currency support
- Authentication