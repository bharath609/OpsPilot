# Demo script

A ten-minute walkthrough that exercises the implemented behaviour. Sign in at
<http://localhost:8080> with password `Passw0rd!`.

## 1. Employee raises an incident

1. Sign in as `employee@acme.test` (tenant `acme`).
2. Open **Tickets → New ticket**, choose **Incident**.
3. Summary: “Checkout latency spike”; description: “Checkout requests time out for all
   customers.”
4. Impact **High**, urgency **High** → create.
5. Point out: priority is derived as **P1**, status is **New**, and an SLA clock is already
   running with a resolution due time.
6. Add a requester comment.

## 2. Agent works the ticket with optimistic locking

1. Sign in as `agent@acme.test` in a second browser (or sign out/in).
2. Open the same ticket, assign it to yourself, move it to **In Progress**, then **Resolve**.
3. Show that each action returns a new version; the header shows the version increasing.
4. Open the same ticket as `agent2@acme.test` and attempt a transition from the stale page:
   the API returns a conflict instead of silently overwriting. Re-open and retry.

## 3. SLA governance

1. Sign in as `lead@acme.test`.
2. Open **SLA governance**: running/at-risk/breached/met counts, P1–P4 policies, business
   calendars, and live clocks.
3. Export the CSV.
4. Open a ticket that was raised outside working hours; explain that due times are computed in
   business time and that clocks pause in `Pending requester`/`Pending vendor`.

## 4. Catalogue, assets, knowledge

1. Open **Service catalogue**, request a standard item, and show the resulting ticket with the
   catalogue reference.
2. Open **Assets**: register a laptop, show models and lifecycle states.
3. Open **Knowledge**: create a draft, edit it (a revision is captured), publish it as `lead`,
   then archive it. Try publishing as an employee → forbidden.

## 5. Change management and CAB

1. As `agent@acme.test`, raise a **High** risk change with implementation and rollback plans
   and assign `approver@acme.test` as approver.
2. Sign in as `approver@acme.test`: only the CAB decision is available; approve it.
3. Back as the agent/lead, mark the change **Implemented**.

## 6. Audit evidence

1. Sign in as `lead@acme.test`, open **Audit trail**.
2. Show the action, entity, summary, chain hash, previous hash, and correlation id for the
   actions just performed.
3. Explain that changing or deleting a row breaks the chain.

## 7. Tenant isolation

1. Sign in as `admin@globex.test` (tenant `globex`).
2. The ticket list contains only Globex data; opening an Acme ticket id returns not found.
3. Note that the tenant is derived from the token, never from the URL or request body.

## 8. Notifications and admin

1. Open **Notifications**: assignment and approval notices, unread badge in the sidebar.
2. As `admin@acme.test`, open **Administration**: invite a user, create a team, manage members,
   and inspect the tenant profile.
