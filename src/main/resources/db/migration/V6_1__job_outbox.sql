-- Outbox rows for asynchronous processing jobs (AI integration spec section 9).
--
-- Submitted jobs whose type is in orci.jobs.dispatch-types get a row in the same transaction as
-- processing_job. The relay publishes rows with published_at IS NULL and records published_at.

CREATE TABLE job_outbox (
    outbox_id     uuid        NOT NULL,
    job_id        uuid        NOT NULL,
    attempt       integer     NOT NULL,
    delay_seconds integer     NOT NULL DEFAULT 0,
    created_at    timestamptz NOT NULL,
    published_at  timestamptz,
    CONSTRAINT pk_job_outbox PRIMARY KEY (outbox_id),
    CONSTRAINT fk_job_outbox_job FOREIGN KEY (job_id)
        REFERENCES processing_job (job_id) ON DELETE CASCADE,
    CONSTRAINT ck_job_outbox_attempt CHECK (attempt >= 1),
    CONSTRAINT ck_job_outbox_delay_seconds CHECK (delay_seconds >= 0)
);

CREATE INDEX ix_job_outbox_unpublished
    ON job_outbox (created_at, outbox_id) WHERE published_at IS NULL;

CREATE INDEX ix_job_outbox_job
    ON job_outbox (job_id, created_at DESC, outbox_id DESC);
