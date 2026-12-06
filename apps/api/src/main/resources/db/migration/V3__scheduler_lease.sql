-- Cross-replica coordination for background schedulers.
-- Rows are seeded with an already-expired lease so the first tick can claim them.
CREATE TABLE scheduler_lease (
    name VARCHAR(100) PRIMARY KEY,
    owner VARCHAR(100) NOT NULL,
    locked_until TIMESTAMP WITH TIME ZONE NOT NULL
);

INSERT INTO scheduler_lease (name, owner, locked_until) VALUES
    ('outbox-relay', '', CURRENT_TIMESTAMP),
    ('sla-evaluator', '', CURRENT_TIMESTAMP);
