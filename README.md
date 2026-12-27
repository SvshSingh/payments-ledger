# Payments ledger

A bank-style service that moves money between accounts and checks its records against the bank's file every night. Java 21, Spring Boot, Spring Batch, Spring Security, SQL Server and React.

The difficult part of payments is not adding and subtracting. It is staying correct when requests repeat, collide or fail half-way. Those cases are tested here against a real SQL Server.

## What it guarantees

| Situation | What happens | How |
|---|---|---|
| The same request arrives 10 times at once | It pays once. Every caller gets the same payment back | A unique `Idempotency-Key` per user, stored in the same transaction as the payment |
| 10 payments try to spend the same money | One succeeds, nine get "insufficient funds" | The account rows stay locked until the transaction ends |
| 300 payments run in both directions between two accounts | All succeed, with no deadlock | Accounts are always locked in the same order |
| A bug tries to overdraw a customer | The database refuses | A `CHECK` constraint, besides the check in the code |
| Any of the above | Each balance equals the sum of its entries, and all entries add up to zero | Double entry: every payment writes two rows, and rows are never changed |

## The nightly check

At 02:00 UTC a Spring Batch job compares yesterday's payments to and from other banks with the file the bank sent. It reports payments missing on either side, different amounts, repeated lines and lines it could not read. An operator works through the list on a small React page.

- Four threads load the file in blocks of 500 lines.
- The date and the file's SHA-256 identify a run, so the same file is never processed twice. A corrected file is a new run, and keeps what an operator has already resolved.
- If a run fails, it can be repeated and starts from a clean state.

## API

| Request | Who | What |
|---|---|---|
| `POST /api/login` | anyone | Returns a token that lasts 30 minutes |
| `POST /api/payments` | customer, teller | Pays. Needs an `Idempotency-Key` header. 201 when new, 200 when repeated |
| `GET /api/accounts` | customer | Own accounts |
| `GET /api/accounts/{number}/entries` | customer | Newest 50 entries, `?before=` for older ones |
| `POST /api/reconciliations/{day}` | operations | Runs the check for one day |
| `GET /api/mismatches` | operations | Open mismatches |
| `POST /api/mismatches/{id}/resolve` | operations | Closes one, with a note |

Amounts are whole numbers of the smallest unit: `1250` is £12.50.

## Run it

Needs Docker. [compose.yaml](compose.yaml) accepts Microsoft's licence for SQL Server Developer edition, which is free and not for production.

```bash
mkdir -p bank-files
DB_PASSWORD='Choose-Your-Own-1' docker compose up --build
```

Open http://localhost:8080 and sign in as `omar` / `omar-demo`. The other sample users are in [application-demo.yml](src/main/resources/application-demo.yml).

## Tests

```bash
mvn verify               # needs Java 21 and Docker
cd web && npm ci && npm test
```

- **Unit tests** (JUnit, Mockito) cover the payment rules and the file format.
- **Integration tests** (Testcontainers) run the whole service over HTTP with SQL Server.
- **Mutation tests** (PIT) change the payment and file code in small ways and fail the build if fewer than 85% of the changes are noticed.
- **React tests** (Testing Library) cover the operator's page.

## Decisions

- **SQL instead of JPA.** The lock hints and the comparison query are the point of the project, and they are easier to review as SQL.
- **The payment is stored before the balance is checked.** Suppose a payment empties an account and its request is sent again. Checking the balance first would answer "insufficient funds" for a payment that went through.
- **Text columns are `NVARCHAR`.** The JDBC driver sends text as `NVARCHAR`. Against a `VARCHAR` column, SQL Server may have to scan the table instead of using the index, and with lock hints a scan also locks accounts that have nothing to do with the payment.
- **Logs are JSON** in the Elastic Common Schema, ready for Elasticsearch and Kibana.

## Limits

- It is one service with sample users. A real bank would use its own identity provider, and would limit login attempts.
- It has not run in production or been load tested. The logs have not been connected to an Elasticsearch server.
- If the process is killed during a nightly run, Spring Batch still sees that run as active until someone marks it as failed.
- One currency per payment, and no fees, reversals or holds.
