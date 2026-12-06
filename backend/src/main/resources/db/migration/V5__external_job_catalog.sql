CREATE SEQUENCE external_job_check_order;

CREATE TABLE external_job_connection (
    id UUID PRIMARY KEY,
    engine TEXT NOT NULL CHECK (engine = 'JENKINS'),
    name VARCHAR(150) NOT NULL CHECK (btrim(name) <> ''),
    url VARCHAR(2048) NOT NULL CHECK (btrim(url) <> ''),
    description VARCHAR(2000),
    ciphertext BYTEA NOT NULL CHECK (octet_length(ciphertext) >= 16),
    nonce BYTEA NOT NULL CHECK (octet_length(nonce) = 12),
    key_id TEXT NOT NULL CHECK (btrim(key_id) <> ''),
    status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    credentials_revision BIGINT NOT NULL DEFAULT 0 CHECK (credentials_revision >= 0),
    check_status TEXT CHECK (check_status IN ('SUCCESS', 'DEGRADED', 'UNREACHABLE')),
    last_checked_at TIMESTAMPTZ,
    last_check_error_code TEXT,
    check_order BIGINT NOT NULL DEFAULT 0,
    check_started_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    archived_at TIMESTAMPTZ,
    UNIQUE (id, engine),
    CHECK ((status = 'INACTIVE') = (archived_at IS NOT NULL)),
    CHECK ((check_status IS NULL) = (last_checked_at IS NULL)),
    CHECK ((check_status IS NULL OR check_status = 'SUCCESS') = (last_check_error_code IS NULL))
);

CREATE UNIQUE INDEX external_job_connection_active_name
    ON external_job_connection (engine, lower(name)) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX external_job_connection_active_url
    ON external_job_connection (engine, url) WHERE status = 'ACTIVE';

CREATE TABLE external_job_definition (
    id UUID PRIMARY KEY,
    connection_id UUID NOT NULL,
    engine TEXT NOT NULL,
    external_id VARCHAR(1024) NOT NULL CHECK (btrim(external_id) <> '' AND octet_length(external_id) <= 2048),
    external_name VARCHAR(1024) NOT NULL CHECK (btrim(external_name) <> ''),
    job_type TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    type_revision BIGINT NOT NULL DEFAULT 0 CHECK (type_revision >= 0),
    detected_job_type TEXT,
    check_status TEXT CHECK (check_status IN ('SUCCESS', 'DEGRADED', 'UNREACHABLE')),
    last_checked_at TIMESTAMPTZ,
    last_check_error_code TEXT,
    check_order BIGINT NOT NULL DEFAULT 0,
    check_started_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_archived_at TIMESTAMPTZ,
    FOREIGN KEY (connection_id, engine) REFERENCES external_job_connection(id, engine),
    UNIQUE (connection_id, external_id),
    CHECK (engine = 'JENKINS' AND job_type IN ('PIPELINE', 'MULTIBRANCH')),
    CHECK (detected_job_type IS NULL OR (detected_job_type IN ('PIPELINE', 'MULTIBRANCH') AND detected_job_type <> job_type)),
    CHECK (status <> 'INACTIVE' OR last_archived_at IS NOT NULL),
    CHECK ((check_status IS NULL) = (last_checked_at IS NULL)),
    CHECK ((check_status IS NULL OR check_status = 'SUCCESS') = (last_check_error_code IS NULL))
);

CREATE TABLE external_job_contract_revision (
    id UUID PRIMARY KEY,
    job_definition_id UUID NOT NULL REFERENCES external_job_definition(id),
    type_revision BIGINT NOT NULL CHECK (type_revision >= 0),
    job_type TEXT NOT NULL CHECK (job_type IN ('PIPELINE', 'MULTIBRANCH')),
    branch VARCHAR(512) NOT NULL,
    revision BIGINT NOT NULL CHECK (revision > 0),
    parameter_snapshot JSONB NOT NULL CHECK (jsonb_typeof(parameter_snapshot) = 'array'),
    contract_hash VARCHAR(64) NOT NULL CHECK (contract_hash ~ '^[0-9a-f]{64}$'),
    synced_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (job_definition_id, type_revision, branch, revision),
    CHECK ((job_type = 'PIPELINE' AND branch = '') OR (job_type = 'MULTIBRANCH' AND btrim(branch) <> ''))
);
