-- ORCI baseline schema: ERD revision 18 (entities.md v0.17), API specification v1.0.
--
-- Conventions
--   * Primary keys are UUIDv7 values assigned by the application (PracticeSession: by the app
--     client). Cross-package references are plain uuid columns in the entities; the foreign keys
--     live only here.
--   * Enumerations are varchar columns restricted by CHECK constraints; the values are the API
--     values of api-spec.md section 2.
--   * JSON payloads are jsonb; points in time are timestamptz.
--   * status_changed_at and request_fingerprint are technical columns that the API does not expose
--     (retention periods, idempotency).
--   * Every ERD relation has a single-column foreign key. A few composite foreign keys additionally
--     keep denormalized or scoped references consistent.
--
-- This file is never edited once merged. Later features add V{feature}_{n}__*.sql files.

-- =================================================================================================
-- A. Accounts and organisation
-- =================================================================================================

CREATE TABLE users (
    user_id           uuid        NOT NULL,
    email             text,
    password_hash     text,
    display_name      text        NOT NULL,
    account_status    varchar(32) NOT NULL,
    timezone          text        NOT NULL DEFAULT 'Asia/Seoul',
    status_changed_at timestamptz NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (user_id),
    CONSTRAINT ck_users_account_status CHECK (account_status IN ('ACTIVE', 'WITHDRAWN'))
);

-- Login ID and search key: unique among non-null values. Withdrawn accounts have no email.
CREATE UNIQUE INDEX ux_users_email ON users (email) WHERE email IS NOT NULL;

CREATE TABLE refresh_token (
    token_id   uuid        NOT NULL,
    user_id    uuid        NOT NULL,
    token_hash text        NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz NOT NULL,
    CONSTRAINT pk_refresh_token PRIMARY KEY (token_id),
    CONSTRAINT uk_refresh_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_refresh_token_user FOREIGN KEY (user_id) REFERENCES users (user_id)
);

CREATE INDEX ix_refresh_token_user ON refresh_token (user_id);

CREATE TABLE part_group (
    group_id          uuid        NOT NULL,
    parent_group_id   uuid,
    root_group_id     uuid        NOT NULL,
    name              text        NOT NULL,
    group_status      varchar(32) NOT NULL,
    status_changed_at timestamptz NOT NULL,
    CONSTRAINT pk_part_group PRIMARY KEY (group_id),
    -- Target of the composite foreign keys that keep root_group_id consistent.
    CONSTRAINT uk_part_group_tree UNIQUE (group_id, root_group_id),
    CONSTRAINT fk_part_group_parent FOREIGN KEY (parent_group_id)
        REFERENCES part_group (group_id),
    CONSTRAINT fk_part_group_root FOREIGN KEY (root_group_id)
        REFERENCES part_group (group_id),
    -- A sub-group belongs to the tree of its parent.
    CONSTRAINT fk_part_group_parent_tree FOREIGN KEY (parent_group_id, root_group_id)
        REFERENCES part_group (group_id, root_group_id),
    CONSTRAINT ck_part_group_status CHECK (group_status IN ('ACTIVE', 'DISCARDED')),
    -- The top group (the orchestra) has no parent and is its own root; every other group has one.
    CONSTRAINT ck_part_group_root CHECK ((parent_group_id IS NULL) = (root_group_id = group_id))
);

CREATE INDEX ix_part_group_parent ON part_group (parent_group_id);
CREATE INDEX ix_part_group_root ON part_group (root_group_id);

CREATE TABLE membership (
    membership_id     uuid        NOT NULL,
    user_id           uuid        NOT NULL,
    group_id          uuid        NOT NULL,
    root_group_id     uuid        NOT NULL,
    role              varchar(32) NOT NULL,
    membership_status varchar(32) NOT NULL,
    status_changed_at timestamptz NOT NULL,
    CONSTRAINT pk_membership PRIMARY KEY (membership_id),
    CONSTRAINT fk_membership_user FOREIGN KEY (user_id) REFERENCES users (user_id),
    CONSTRAINT fk_membership_group FOREIGN KEY (group_id) REFERENCES part_group (group_id),
    CONSTRAINT fk_membership_root_group FOREIGN KEY (root_group_id)
        REFERENCES part_group (group_id),
    -- root_group_id is the root of the membership's group.
    CONSTRAINT fk_membership_group_tree FOREIGN KEY (group_id, root_group_id)
        REFERENCES part_group (group_id, root_group_id),
    CONSTRAINT ck_membership_role CHECK (role IN ('LEADER', 'MEMBER')),
    CONSTRAINT ck_membership_status CHECK (membership_status IN ('ACTIVE', 'WITHDRAWN'))
);

-- A user has at most one active membership per orchestra tree.
CREATE UNIQUE INDEX ux_membership_active_user_root
    ON membership (user_id, root_group_id) WHERE membership_status = 'ACTIVE';
-- A group has at most one active LEADER.
CREATE UNIQUE INDEX ux_membership_active_leader
    ON membership (group_id) WHERE role = 'LEADER' AND membership_status = 'ACTIVE';
CREATE INDEX ix_membership_user ON membership (user_id);
CREATE INDEX ix_membership_group ON membership (group_id);
CREATE INDEX ix_membership_root_group ON membership (root_group_id);

CREATE TABLE announcement (
    announcement_id uuid        NOT NULL,
    group_id        uuid        NOT NULL,
    author_id       uuid        NOT NULL,
    body            text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT pk_announcement PRIMARY KEY (announcement_id),
    CONSTRAINT fk_announcement_group FOREIGN KEY (group_id) REFERENCES part_group (group_id),
    CONSTRAINT fk_announcement_author FOREIGN KEY (author_id) REFERENCES users (user_id)
);

CREATE INDEX ix_announcement_group_created ON announcement (group_id, created_at DESC);
CREATE INDEX ix_announcement_author ON announcement (author_id);

-- =================================================================================================
-- B. Scores, parts and versions
-- =================================================================================================

CREATE TABLE instrument (
    instrument_id uuid NOT NULL,
    name          text NOT NULL,
    CONSTRAINT pk_instrument PRIMARY KEY (instrument_id),
    CONSTRAINT uk_instrument_name UNIQUE (name)
);

CREATE TABLE score (
    score_id    uuid        NOT NULL,
    group_id    uuid        NOT NULL,
    title       text        NOT NULL,
    song_title  text        NOT NULL,
    source_type varchar(32) NOT NULL,
    CONSTRAINT pk_score PRIMARY KEY (score_id),
    CONSTRAINT fk_score_group FOREIGN KEY (group_id) REFERENCES part_group (group_id),
    CONSTRAINT ck_score_source_type CHECK (source_type IN ('UPLOADED', 'PROVIDED'))
);

CREATE INDEX ix_score_group ON score (group_id);

CREATE TABLE score_part (
    score_part_id uuid NOT NULL,
    score_id      uuid NOT NULL,
    instrument_id uuid,
    part_name     text NOT NULL,
    CONSTRAINT pk_score_part PRIMARY KEY (score_part_id),
    CONSTRAINT fk_score_part_score FOREIGN KEY (score_id) REFERENCES score (score_id),
    CONSTRAINT fk_score_part_instrument FOREIGN KEY (instrument_id)
        REFERENCES instrument (instrument_id)
);

CREATE INDEX ix_score_part_score ON score_part (score_id);
CREATE INDEX ix_score_part_instrument ON score_part (instrument_id);

CREATE TABLE score_version (
    version_id        uuid        NOT NULL,
    score_id          uuid        NOT NULL,
    base_version_id   uuid,
    created_by        uuid,
    published_by      uuid,
    version_status    varchar(32) NOT NULL,
    created_at        timestamptz NOT NULL,
    change_summary    text,
    status_changed_at timestamptz NOT NULL,
    CONSTRAINT pk_score_version PRIMARY KEY (version_id),
    -- Target of the composite foreign key that keeps the base version in the same score.
    CONSTRAINT uk_score_version_score UNIQUE (version_id, score_id),
    CONSTRAINT fk_score_version_score FOREIGN KEY (score_id) REFERENCES score (score_id),
    CONSTRAINT fk_score_version_base FOREIGN KEY (base_version_id)
        REFERENCES score_version (version_id),
    -- A version is derived from a version of the same score.
    CONSTRAINT fk_score_version_base_same_score FOREIGN KEY (base_version_id, score_id)
        REFERENCES score_version (version_id, score_id),
    CONSTRAINT fk_score_version_created_by FOREIGN KEY (created_by) REFERENCES users (user_id),
    CONSTRAINT fk_score_version_published_by FOREIGN KEY (published_by)
        REFERENCES users (user_id),
    CONSTRAINT ck_score_version_status
        CHECK (version_status IN ('DRAFT', 'ACTIVE', 'SUPERSEDED', 'DISCARDED'))
);

-- A score has at most one open draft.
CREATE UNIQUE INDEX ux_score_version_one_draft
    ON score_version (score_id) WHERE version_status = 'DRAFT';
-- A score has at most one active version. Publishing must supersede the previous active version
-- before it activates the new one (the index is checked per statement).
CREATE UNIQUE INDEX ux_score_version_one_active
    ON score_version (score_id) WHERE version_status = 'ACTIVE';
CREATE INDEX ix_score_version_score ON score_version (score_id);
CREATE INDEX ix_score_version_base ON score_version (base_version_id);
CREATE INDEX ix_score_version_created_by ON score_version (created_by);

CREATE TABLE score_file (
    file_id    uuid        NOT NULL,
    version_id uuid        NOT NULL,
    file_uri   text        NOT NULL,
    file_type  varchar(32) NOT NULL,
    file_order integer     NOT NULL,
    CONSTRAINT pk_score_file PRIMARY KEY (file_id),
    CONSTRAINT uk_score_file_version_order UNIQUE (version_id, file_order),
    CONSTRAINT fk_score_file_version FOREIGN KEY (version_id)
        REFERENCES score_version (version_id),
    CONSTRAINT ck_score_file_type CHECK (file_type IN ('PDF', 'IMAGE'))
);

-- Derived versions share objects; an object is deleted only when no row points to it any more.
CREATE INDEX ix_score_file_uri ON score_file (file_uri);

-- =================================================================================================
-- B'. Measures, elements, annotations and accompaniment
-- =================================================================================================

CREATE TABLE measure (
    measure_id     uuid    NOT NULL,
    version_id     uuid    NOT NULL,
    score_part_id  uuid    NOT NULL,
    stable_key     text    NOT NULL,
    display_number text    NOT NULL,
    play_order     integer NOT NULL,
    is_excluded    boolean NOT NULL DEFAULT false,
    CONSTRAINT pk_measure PRIMARY KEY (measure_id),
    -- Target of the composite foreign key that keeps annotations on measures of their version.
    CONSTRAINT uk_measure_version UNIQUE (measure_id, version_id),
    -- stable_key identifies a measure within one version and part.
    CONSTRAINT uk_measure_stable_key UNIQUE (version_id, score_part_id, stable_key),
    CONSTRAINT fk_measure_version FOREIGN KEY (version_id) REFERENCES score_version (version_id),
    CONSTRAINT fk_measure_score_part FOREIGN KEY (score_part_id)
        REFERENCES score_part (score_part_id)
);

CREATE INDEX ix_measure_version_part ON measure (version_id, score_part_id, play_order);
CREATE INDEX ix_measure_score_part ON measure (score_part_id);

CREATE TABLE music_element (
    element_id         uuid             NOT NULL,
    measure_id         uuid             NOT NULL,
    stable_key         text             NOT NULL,
    element_type       varchar(32)      NOT NULL,
    beat_offset        double precision NOT NULL,
    duration           double precision NOT NULL,
    value_payload      jsonb            NOT NULL,
    source_position    jsonb            NOT NULL,
    recognition_status varchar(32)      NOT NULL,
    CONSTRAINT pk_music_element PRIMARY KEY (element_id),
    -- Target of the composite foreign key that keeps feedback elements in their measure.
    CONSTRAINT uk_music_element_measure UNIQUE (element_id, measure_id),
    -- stable_key identifies an element within its measure; also serves lookups by measure_id.
    CONSTRAINT uk_music_element_stable_key UNIQUE (measure_id, stable_key),
    CONSTRAINT fk_music_element_measure FOREIGN KEY (measure_id) REFERENCES measure (measure_id),
    CONSTRAINT ck_music_element_type
        CHECK (element_type IN ('NOTE', 'REST', 'REHEARSAL_LETTER', 'CUE', 'SYMBOL')),
    CONSTRAINT ck_music_element_recognition_status
        CHECK (recognition_status IN ('RECOGNIZED', 'UNCERTAIN', 'CORRECTED', 'USER_ADDED'))
);

CREATE TABLE annotation (
    annotation_id   uuid        NOT NULL,
    version_id      uuid        NOT NULL,
    author_id       uuid,
    measure_id      uuid,
    source_position jsonb       NOT NULL,
    annotation_type varchar(32) NOT NULL,
    content_payload jsonb       NOT NULL,
    visibility      varchar(32) NOT NULL,
    detached        boolean     NOT NULL DEFAULT false,
    CONSTRAINT pk_annotation PRIMARY KEY (annotation_id),
    CONSTRAINT fk_annotation_version FOREIGN KEY (version_id)
        REFERENCES score_version (version_id),
    CONSTRAINT fk_annotation_author FOREIGN KEY (author_id) REFERENCES users (user_id),
    CONSTRAINT fk_annotation_measure FOREIGN KEY (measure_id) REFERENCES measure (measure_id),
    -- An annotation links only to a measure of its own version.
    CONSTRAINT fk_annotation_measure_same_version FOREIGN KEY (measure_id, version_id)
        REFERENCES measure (measure_id, version_id),
    CONSTRAINT ck_annotation_type CHECK (annotation_type IN ('STROKE', 'MEMO', 'SYMBOL')),
    CONSTRAINT ck_annotation_visibility CHECK (visibility IN ('PRIVATE', 'SHARED'))
);

CREATE INDEX ix_annotation_version ON annotation (version_id);
CREATE INDEX ix_annotation_measure ON annotation (measure_id);
CREATE INDEX ix_annotation_author ON annotation (author_id);

CREATE TABLE accompaniment_part (
    accompaniment_id    uuid        NOT NULL,
    version_id          uuid        NOT NULL,
    score_part_id       uuid        NOT NULL,
    playback_data_ref   text,
    availability_status varchar(32) NOT NULL,
    CONSTRAINT pk_accompaniment_part PRIMARY KEY (accompaniment_id),
    CONSTRAINT fk_accompaniment_part_version FOREIGN KEY (version_id)
        REFERENCES score_version (version_id),
    CONSTRAINT fk_accompaniment_part_score_part FOREIGN KEY (score_part_id)
        REFERENCES score_part (score_part_id),
    CONSTRAINT ck_accompaniment_part_status
        CHECK (availability_status IN ('PENDING', 'AVAILABLE', 'UNAVAILABLE')),
    -- A part is available exactly when it has (non-blank) playback data.
    CONSTRAINT ck_accompaniment_part_playback CHECK (
        (availability_status = 'AVAILABLE'
            AND playback_data_ref IS NOT NULL AND btrim(playback_data_ref) <> '')
        OR (availability_status <> 'AVAILABLE' AND playback_data_ref IS NULL))
);

CREATE INDEX ix_accompaniment_part_version ON accompaniment_part (version_id);
CREATE INDEX ix_accompaniment_part_score_part ON accompaniment_part (score_part_id);

-- =================================================================================================
-- C. Practice, analysis and results
-- =================================================================================================

CREATE TABLE practice_session (
    session_id             uuid             NOT NULL,
    user_id                uuid             NOT NULL,
    version_id             uuid             NOT NULL,
    score_part_id          uuid             NOT NULL,
    range_snapshot         jsonb            NOT NULL,
    bpm                    double precision NOT NULL,
    judgment_snapshot      jsonb            NOT NULL,
    accompaniment_snapshot jsonb            NOT NULL,
    started_at             timestamptz      NOT NULL,
    ended_at               timestamptz,
    session_status         varchar(32)      NOT NULL,
    credited_seconds       bigint           NOT NULL DEFAULT 0,
    request_fingerprint    text             NOT NULL,
    CONSTRAINT pk_practice_session PRIMARY KEY (session_id),
    CONSTRAINT fk_practice_session_user FOREIGN KEY (user_id) REFERENCES users (user_id),
    CONSTRAINT fk_practice_session_version FOREIGN KEY (version_id)
        REFERENCES score_version (version_id),
    CONSTRAINT fk_practice_session_score_part FOREIGN KEY (score_part_id)
        REFERENCES score_part (score_part_id),
    CONSTRAINT ck_practice_session_status
        CHECK (session_status IN ('IN_PROGRESS', 'ENDED', 'ABORTED')),
    CONSTRAINT ck_practice_session_credited CHECK (credited_seconds >= 0),
    CONSTRAINT ck_practice_session_time_order CHECK (ended_at IS NULL OR ended_at >= started_at)
);

CREATE INDEX ix_practice_session_user_started ON practice_session (user_id, started_at);
CREATE INDEX ix_practice_session_version ON practice_session (version_id);
CREATE INDEX ix_practice_session_score_part ON practice_session (score_part_id);
-- Stale in-progress sessions are closed by a scheduler.
CREATE INDEX ix_practice_session_in_progress
    ON practice_session (started_at) WHERE session_status = 'IN_PROGRESS';

-- Deleting a session deletes its runs, their feedback and its report (E-9).
CREATE TABLE practice_run (
    run_id              uuid        NOT NULL,
    session_id          uuid        NOT NULL,
    run_number          integer     NOT NULL,
    range_snapshot      jsonb       NOT NULL,
    started_at          timestamptz NOT NULL,
    ended_at            timestamptz NOT NULL,
    request_fingerprint text        NOT NULL,
    CONSTRAINT pk_practice_run PRIMARY KEY (run_id),
    CONSTRAINT uk_practice_run_session_number UNIQUE (session_id, run_number),
    CONSTRAINT fk_practice_run_session FOREIGN KEY (session_id)
        REFERENCES practice_session (session_id) ON DELETE CASCADE,
    CONSTRAINT ck_practice_run_time_order CHECK (ended_at > started_at)
);

CREATE TABLE comprehensive_feedback (
    feedback_id         uuid             NOT NULL,
    run_id              uuid             NOT NULL,
    measure_id          uuid             NOT NULL,
    element_id          uuid,
    metric_type         text             NOT NULL,
    basis_snapshot      jsonb            NOT NULL,
    observation_payload jsonb            NOT NULL,
    judgment_status     varchar(32)      NOT NULL,
    confidence          double precision NOT NULL,
    analyzer_version    text             NOT NULL,
    CONSTRAINT pk_comprehensive_feedback PRIMARY KEY (feedback_id),
    CONSTRAINT fk_comprehensive_feedback_run FOREIGN KEY (run_id)
        REFERENCES practice_run (run_id) ON DELETE CASCADE,
    CONSTRAINT fk_comprehensive_feedback_measure FOREIGN KEY (measure_id)
        REFERENCES measure (measure_id),
    CONSTRAINT fk_comprehensive_feedback_element FOREIGN KEY (element_id)
        REFERENCES music_element (element_id),
    -- A feedback element belongs to the feedback measure.
    CONSTRAINT fk_comprehensive_feedback_element_measure FOREIGN KEY (element_id, measure_id)
        REFERENCES music_element (element_id, measure_id),
    CONSTRAINT ck_comprehensive_feedback_judgment CHECK (judgment_status IN
        ('WITHIN', 'OUT_OF_RANGE', 'MISSED', 'DEFERRED', 'UNSUPPORTED', 'NOT_EVALUATED'))
);

CREATE INDEX ix_comprehensive_feedback_run ON comprehensive_feedback (run_id);
CREATE INDEX ix_comprehensive_feedback_measure ON comprehensive_feedback (measure_id);
CREATE INDEX ix_comprehensive_feedback_element ON comprehensive_feedback (element_id);

CREATE TABLE practice_report (
    report_id        uuid  NOT NULL,
    session_id       uuid  NOT NULL,
    coverage_payload jsonb NOT NULL,
    summary_payload  jsonb NOT NULL,
    problem_ranges   jsonb NOT NULL,
    CONSTRAINT pk_practice_report PRIMARY KEY (report_id),
    -- At most one report per session.
    CONSTRAINT uk_practice_report_session UNIQUE (session_id),
    CONSTRAINT fk_practice_report_session FOREIGN KEY (session_id)
        REFERENCES practice_session (session_id) ON DELETE CASCADE
);

-- =================================================================================================
-- D. Jobs
-- =================================================================================================

CREATE TABLE processing_job (
    job_id         uuid        NOT NULL,
    job_type       varchar(32) NOT NULL,
    version_id     uuid        NOT NULL,
    status         varchar(32) NOT NULL,
    attempt        integer     NOT NULL DEFAULT 0,
    requested_by   uuid,
    requested_at   timestamptz NOT NULL,
    started_at     timestamptz,
    finished_at    timestamptz,
    result_ref     text,
    error_code     text,
    worker_version text        NOT NULL,
    CONSTRAINT pk_processing_job PRIMARY KEY (job_id),
    CONSTRAINT fk_processing_job_version FOREIGN KEY (version_id)
        REFERENCES score_version (version_id),
    CONSTRAINT fk_processing_job_requested_by FOREIGN KEY (requested_by)
        REFERENCES users (user_id),
    CONSTRAINT ck_processing_job_type
        CHECK (job_type IN ('RECOGNITION', 'ACCOMPANIMENT', 'PDF_EXPORT')),
    CONSTRAINT ck_processing_job_status
        CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED')),
    CONSTRAINT ck_processing_job_attempt CHECK (attempt BETWEEN 0 AND 3)
);

CREATE INDEX ix_processing_job_version_type
    ON processing_job (version_id, job_type, requested_at DESC);
CREATE INDEX ix_processing_job_requested_by ON processing_job (requested_by);

-- =================================================================================================
-- Seed: instrument reference data (fixed UUIDv7 keys, timestamp 2026-12-15T00:00:00Z)
-- =================================================================================================

INSERT INTO instrument (instrument_id, name) VALUES
    ('01a276ff-b800-7000-8000-000000000001', '피콜로'),
    ('01a276ff-b800-7000-8000-000000000002', '플루트'),
    ('01a276ff-b800-7000-8000-000000000003', '오보에'),
    ('01a276ff-b800-7000-8000-000000000004', '잉글리시 호른'),
    ('01a276ff-b800-7000-8000-000000000005', '클라리넷'),
    ('01a276ff-b800-7000-8000-000000000006', '베이스 클라리넷'),
    ('01a276ff-b800-7000-8000-000000000007', '바순'),
    ('01a276ff-b800-7000-8000-000000000008', '알토 색소폰'),
    ('01a276ff-b800-7000-8000-000000000009', '테너 색소폰'),
    ('01a276ff-b800-7000-8000-00000000000a', '바리톤 색소폰'),
    ('01a276ff-b800-7000-8000-00000000000b', '호른'),
    ('01a276ff-b800-7000-8000-00000000000c', '트럼펫'),
    ('01a276ff-b800-7000-8000-00000000000d', '트롬본'),
    ('01a276ff-b800-7000-8000-00000000000e', '베이스 트롬본'),
    ('01a276ff-b800-7000-8000-00000000000f', '유포니엄'),
    ('01a276ff-b800-7000-8000-000000000010', '튜바'),
    ('01a276ff-b800-7000-8000-000000000011', '팀파니'),
    ('01a276ff-b800-7000-8000-000000000012', '타악기'),
    ('01a276ff-b800-7000-8000-000000000013', '피아노'),
    ('01a276ff-b800-7000-8000-000000000014', '하프'),
    ('01a276ff-b800-7000-8000-000000000015', '바이올린'),
    ('01a276ff-b800-7000-8000-000000000016', '비올라'),
    ('01a276ff-b800-7000-8000-000000000017', '첼로'),
    ('01a276ff-b800-7000-8000-000000000018', '콘트라베이스');
