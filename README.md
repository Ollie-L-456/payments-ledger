# Payments Ledger API

A double-entry payments ledger API built with Java 21 and Spring Boot, with atomic transactions, idempotency keys, overdraft protection and a database-backed ledger.

## Why I built this
I wanted to understand how payment companies make sure money is never created or lost, even under retries and concurrent requests. I also wanted to learn how to implement APIs and better develop my understanding of git and github.

## Features
- **Double-entry bookkeeping:** every transaction's debits and credits sum to zero.
- **Deposits, withdrawals, transfers and refunds** through a `PaymentService`.
- Create accounts and check balances
- Transfer money between accounts using double-entry bookkeeping
- Idempotent transfers via an `Idempotency-Key` header, so retries never double-charge. Reusing the same key for a different request is rejected so no conflicts arise.
- **Overdraft protection:** Withdrawals and transfers that exceed the balance are rejected. Simultaneous requests aren't fully protected yet (see What I'd add next).
- Amounts stored as integer minor units (pence) to avoid floating-point errors
- Intentionally excluded a balance field in Account to limit potential scams from anyone able to change an account field.
- **Reversal, not edits:** entries are append-only; so mistakes are corrected by posting an inverse transaction.
- **Historical Balances:** Can get the balance of an account at a certain date.
- **Account status:** accounts can be frozen or closed; non-active accounts can't send or receive money, but their history stays readable.
- **Persistent storage:** accounts and transactions are saved to a database (H2 via Spring Data JPA), so data survives restarts.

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
- **Balances are calculated:** Balances are calculated directly from entries so the balance cannot be directly edited. This prevents scams because any unauthorized changes have to be filed as transactions, which can be reversed if needed.
- **Account types follow accounting conventions.** Customer accounts are `LIABILITY` (money the business owes them); the bank's cash is an `ASSET`. Balances are shown with their natural sign via `AccountType.toNormalBalance`.
- **Transaction types are an enum stored by the ledger.** A generic metadata map would be more flexible, but an enum is type-checked and makes statements and reports simple. Helps prevent invalid transactions.
- **Refunds use an allow-list.** Only `TRANSFER` transactions can be refunded, so new transaction types are non-refundable by default.
- **Account status is enforced in the ledger.** Status changes are separate methods (`freezeAccount`, `unfreezeAccount`, `closeAccount`), so illegal moves like reopening a closed account can't be expressed.
- **Idempotency is enforced in the ledger.** Same key + same request returns the original transaction; same key + different request throws `IdempotencyConflictException`. `InMemoryLedger` stores the original request for each key; `JpaLedger` compares a retry against the stored transaction (type, description, linked transaction and every entry), so it doesn't need a separate requests table. The idempotency key column is also `unique` in the database as a backstop.
- **One interface, two ledgers.** `ILedger` has an in-memory implementation and a JPA one. The app uses `JpaLedger`; switching is a one-line change in `LedgerConfig`.
- **Domain records are separate from database entities.** `Account`, `Transaction` and `Entry` stay immutable records; `AccountEntity`, `TransactionEntity` and `EntryEntity` handle the database mapping and convert with `fromDomain` / `toDomain`.
- **Entries can't be edited in the database either.** Entry and transaction columns are `updatable = false`, matching the "reverse, never edit" rule.
- **Concurrency:** `InMemoryLedger`'s public methods are `synchronized`, so each operation runs as one indivisible step. `JpaLedger` runs each operation in a database transaction (`@Transactional`), so a failed check saves nothing, but it does not lock rows yet: two withdrawals at the same moment could both pass the funds check. See "What I'd add next".

## Status
The core ledger, payment service, HTTP API and database-backed ledger are complete.
Test count: 217 (200 unit and database tests plus 17 API tests).

## Running locally
./gradlew bootRun

## Storage
Data is stored in an H2 file database under `data/` (ignored by git), so it survives restarts.
The system `Bank` and `Fees` accounts are created on first start and reused after that.
Tests use a separate in-memory database (`src/test/resources/application.properties`), so they never touch real data.

## Testing
The Tests cover:
- **Ledger:** balances, multi-entry transactions, unbalanced and single-entry rejection, overdrafts, idempotent retries and key conflicts, reversals (including no double refunds), and balances and entries over time.
- **Payment service:** deposits, withdrawals, transfers and refunds, plus validation of amounts, currencies, account types and idempotency keys.
- **Contract tests:** the 58 ledger tests live in an abstract `LedgerContractTest` and run against both `InMemoryLedger` and `JpaLedger`, so both implementations must behave identically.
- **Persistence:** entity mapping round trips, and repository queries against a real H2 database (balances as of a time, history between two times, idempotency key lookups and the unique constraint).
- **API:** MockMvc tests for most endpoints and error statuses; the 409 conflict and unfreeze aren't covered yet..
- All tests require java 21, the Gradle wrapper is included.
- All tests pass.

## What I'd add next
- Row locking in `JpaLedger` (lock the account rows during a posting) so concurrent withdrawals can't overdraw an account
- Reserved names or a separate flag for system accounts: they're currently found by name, so a customer account called "Bank" or "Fees" would clash with them
- A production database such as PostgreSQL
- Multi-currency support
- Authentication
