# payments-ledger
A double-entry payments ledger API in Java, with atomic transfers, idempotency keys, and concurrency-safe balances.
# Payments Ledger API

A double-entry payments ledger API built with Java, featuring atomic transfers, idempotency keys and concurrency-safe balances.

## Why I built this
I wanted to understand how payment companies make sure money is never created or lost, even under retries and concurrent requests.

## Features
- Create accounts and check balances
- Transfer money between accounts using double-entry bookkeeping
- Idempotent transfers via an `Idempotency-Key` header, so retries never double-charge
- Overdraft protection
- Amounts stored as integer minor units (pennies) to avoid floating-point errors
- Intentionally excluded a balance field in Account to limit potential scams from anyone able to change an account field

## API
| Method | Endpoint | Description |
|---|---|---|
| POST | /accounts | Create an account |
| GET | /accounts/{id} | Get balance |
| POST | /transfers | Move money between accounts |
| GET | /accounts/{id}/entries | Transaction history |

## Design decisions
- **Double-entry:** every transfer writes a debit and a credit that sum to zero.
- **Atomicity:** each transfer runs in a single database transaction.
- **Concurrency:** (explain your locking approach here)

## Running locally
```
(fill in once built, e.g. ./mvnw spring-boot:run or docker compose up)
```

## Testing
I Will use JUnit to write intial tests for each aspect of my implementation before writing each implmentation
(how to run the tests, and what they cover)

## What I'd add next
- Multi-currency support
- Authentication