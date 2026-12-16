# REST API

[Back to the README](../README.md) · [Architecture](ARCHITECTURE.md) · [Deployment](DEPLOYMENT.md)

- Base path `/api`. Bodies are JSON, except sign-in, which is form-encoded.
- Authentication is a **session cookie**. Every endpoint needs a signed-in user unless marked public.
- Every `POST` and `PUT`, including sign-in and sign-out, needs the **CSRF header**.
- There are no CORS rules: the API is used from the same origin.
- All examples use made-up data.

## Errors

```json
{"status": 409, "message": "Insufficient departmental budget"}
```

| Status | Meaning |
|---|---|
| 400 | Invalid field, malformed JSON, or total too large |
| 401 | Not signed in, wrong email or password, or the account changed since sign-in |
| 403 | Missing or wrong CSRF token, role not allowed, or not permitted on a request you can see |
| 404 | No such record, **or** you may not see it (the two look the same) |
| 409 | A business rule or a concurrent change prevents the operation |
| 429 | Too many sign-in attempts; see `Retry-After` |

## Authentication

| Method and path | Access | Request | Success |
|---|---|---|---|
| `GET /api/auth/csrf` | Public | | `200` token |
| `POST /api/auth/login` | Public | Form fields `email`, `password` | `200`, empty body |
| `GET /api/auth/me` | Signed in | | `200` current user |
| `POST /api/auth/logout` | Public | | `204` |

```json
{"headerName": "X-CSRF-TOKEN", "token": "<token>"}
```

```json
{"id": 2, "fullName": "IT Manager One", "email": "manager1.it@procureflow.example",
 "role": "MANAGER", "department": {"id": 1, "name": "IT"}}
```

**Sequence:** get a token, sign in with it, then **get a new token** (sign-in and sign-out discard the old one). Send
it in the header named by `headerName`.

**Sign-in limit:** 5 failed attempts for the same client and email, or 30 per client, in 15 minutes give `429` with
`Retry-After`. Successful sign-ins are not counted.

Passwords may be at most 72 bytes in UTF-8. Sessions expire after 30 minutes without activity.

## Purchase requests

All roles may create requests. You change only your own, and only while it is a `DRAFT`.

| Method and path | Does | Success |
|---|---|---|
| `POST /api/requests` | Create a draft | `201` with `Location` |
| `GET /api/requests` | Your own requests, newest first, without items | `200` |
| `GET /api/requests/{id}` | One request with its items | `200` |
| `PUT /api/requests/{id}` | Replace your draft's title, justification and items | `200` |
| `POST /api/requests/{id}/submit` | Submit your draft (no body) | `200` |
| `GET /api/requests/{id}/history` | Workflow history, oldest first | `200` |

Body for `POST` and `PUT`:

```json
{
  "title": "Laptop stands",
  "justification": "For the new joiners",
  "items": [
    {"itemName": "Stand", "quantity": 3, "unitPrice": 1250.50},
    {"itemName": "USB-C cable", "quantity": 2, "unitPrice": 499.00}
  ]
}
```

Response:

```json
{
  "id": 1,
  "title": "Laptop stands",
  "justification": "For the new joiners",
  "status": "DRAFT",
  "totalAmount": 4749.50,
  "requester": {"id": 1, "fullName": "IT Employee"},
  "department": {"id": 1, "name": "IT"},
  "createdAt": "2026-12-11T06:00:00Z",
  "updatedAt": "2026-12-11T06:00:00Z",
  "submittedAt": null,
  "items": [
    {"id": 1, "itemName": "Stand", "quantity": 3, "unitPrice": 1250.50, "lineTotal": 3751.50},
    {"id": 2, "itemName": "USB-C cable", "quantity": 2, "unitPrice": 499.00, "lineTotal": 998.00}
  ]
}
```

Items in the list response are omitted: `id`, `title`, `status`, `totalAmount`, `createdAt`, `updatedAt`,
`submittedAt`.

**Validation**

- `title` (max 150) and `justification` (max 2000) must not be blank.
- `items` must be present, with at most 50 entries. A draft may have `[]`; submission needs at least one.
- `itemName` not blank (max 150); `quantity` a whole number above 0; `unitPrice` above 0 with at most 2 decimals.
- Requester, department, status, total and timestamps are set by the server.
- Submission needs a total within the department's available budget; otherwise `409` and the request stays a draft.

**Who can read a request**

| | Own | Others' drafts | Others' submitted requests |
|---|---|---|---|
| Employee | yes | no | no |
| Manager | yes | no | own department |
| Finance | yes | no | all departments |

History entry:

```json
{"id": 1, "action": "SUBMIT", "previousStatus": "DRAFT", "resultingStatus": "PENDING_MANAGER",
 "comments": null, "actedBy": {"id": 1, "fullName": "IT Employee"}, "actedAt": "2026-12-11T06:05:00Z"}
```

`action` is `SUBMIT`, `APPROVE` or `REJECT`.

## Approvals

| Method and path | Role | Success |
|---|---|---|
| `GET /api/approvals/pending` | Manager, Finance | `200`, oldest submitted first |
| `POST /api/requests/{id}/approve` | Manager, Finance | `200`, the updated request |
| `POST /api/requests/{id}/reject` | Manager, Finance | `200`, the updated request |

A manager's queue is their department's `PENDING_MANAGER` requests; Finance's is every `PENDING_FINANCE` request.
Your own requests never appear.

```json
{"expectedStatus": "PENDING_MANAGER", "comments": "Approved for Q1"}
```

```json
{"expectedStatus": "PENDING_FINANCE", "reason": "Over plan"}
```

`expectedStatus` is required: it is the stage you were looking at, so a stale or repeated action is refused instead
of acting on a request that has moved on. `comments` is optional and `reason` is required; both max 1000.

Queue item:

```json
{"id": 7, "title": "Monitor arms", "status": "PENDING_MANAGER", "totalAmount": 12000.00,
 "requester": {"id": 1, "fullName": "IT Employee"}, "department": {"id": 1, "name": "IT"},
 "submittedAt": "2026-12-11T06:05:00Z"}
```

### Order of checks

When several problems apply, the first one decides the response.

1. Not signed in: `401`. Role not allowed on the endpoint: `403`.
2. Account inactive, or role or department changed: `401`, session ended.
3. Invalid input, including an `expectedStatus` that is not a pending stage: `400`.
4. Request missing or not visible to you: `404`.
5. Your own request: `403`.
6. Request is a draft, approved or rejected: `409`.
7. You are not the approver for its current stage: `403`.
8. `expectedStatus` differs from the current stage: `409`.
9. Final approval only: no budget, or not enough available: `409`.

## Budgets

| Method and path | Role | Success |
|---|---|---|
| `GET /api/budgets` | All | `200`. Finance: every department; others: their own |
| `GET /api/budgets/{departmentId}` | All (own department; Finance any) | `200` |
| `PUT /api/budgets/{departmentId}/allocation` | Finance | `200`, the updated budget |
| `GET /api/budgets/{departmentId}/history` | Finance | `200`, newest first |

```json
{"allocatedAmount": 600000.00, "reason": "Extra project"}
```

```json
{"departmentId": 1, "departmentName": "IT", "allocatedAmount": 600000.00,
 "committedAmount": 25600.01, "availableAmount": 574399.99}
```

The allocation has at most 2 decimals, is not negative and can never be below the committed amount; an unchanged
value is refused (`409`). `reason` is required (max 500). Budgets are not created through the API.

History entry:

```json
{"id": 3, "previousAllocatedAmount": 500000.00, "newAllocatedAmount": 600000.00, "reason": "Extra project",
 "actedBy": {"id": 6, "fullName": "Finance Officer"}, "adjustedAt": "2026-12-11T07:00:00Z"}
```

## Health

`GET /actuator/health/readiness` is public and returns `200 {"status":"UP"}`, or `503` when the database cannot be
reached. No other management endpoint is exposed.

## Verifying the API

```powershell
.\scripts\run-api-verification.ps1
```

This starts a second copy of the application on port 8081 against the `_test` database, adds demo users there only,
runs authentication, request, approval and budget checks over real HTTP, and stops what it started. Safeguards:

- It refuses a database whose name does not end in `_test`, and never uses port 8080.
- Writing checks run only after the script proves that the listener on the port is the application it started.
- If the test database already has demo users, enter the password they were created with; no account is changed.
- Each successful run **permanently adds** records to the test database (requests titled `API-VERIFY ...`, committed
  budget and allocation changes). Nothing is deleted.

`.\scripts\verify-api.ps1` runs the read-only authentication checks against an application already on port 8080.
