CREATE SEQUENCE nexus_check_order;

CREATE TABLE nexus_connection (
    id UUID PRIMARY KEY,
    name VARCHAR(150) NOT NULL CHECK (btrim(name) <> ''),
    url VARCHAR(2048) NOT NULL CHECK (btrim(url) <> ''),
    description VARCHAR(2000),
    ciphertext BYTEA NOT NULL CHECK (octet_length(ciphertext) >= 16),
    nonce BYTEA NOT NULL CHECK (octet_length(nonce) = 12),
    key_id TEXT NOT NULL CHECK (btrim(key_id) <> ''),
    status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    credentials_revision BIGINT NOT NULL DEFAULT 0 CHECK (credentials_revision >= 0),
    verification_status TEXT NOT NULL DEFAULT 'NOT_VERIFIED',
    check_status TEXT,
    last_checked_at TIMESTAMPTZ,
    last_check_error_code TEXT,
    check_order BIGINT NOT NULL DEFAULT 0,
    check_started_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    deactivated_at TIMESTAMPTZ,
    CHECK ((status = 'INACTIVE') = (deactivated_at IS NOT NULL)),
    CHECK ((
        (verification_status = 'NOT_VERIFIED' AND check_status IS NULL AND last_checked_at IS NULL AND last_check_error_code IS NULL)
        OR (verification_status = 'VERIFIED' AND check_status = 'SUCCESS' AND last_checked_at IS NOT NULL AND last_check_error_code IS NULL)
        OR (verification_status = 'CHECK_FAILED' AND check_status IN ('DEGRADED', 'UNREACHABLE') AND last_checked_at IS NOT NULL AND last_check_error_code IS NOT NULL)
    ) IS TRUE)
);

CREATE UNIQUE INDEX nexus_connection_active_name ON nexus_connection (lower(name)) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX nexus_connection_active_url ON nexus_connection (url) WHERE status = 'ACTIVE';

CREATE TABLE nexus_repository (
    id UUID PRIMARY KEY,
    nexus_connection_id UUID NOT NULL REFERENCES nexus_connection(id),
    name VARCHAR(255) NOT NULL CHECK (btrim(name) <> ''),
    type TEXT NOT NULL CHECK (type IN ('SNAPSHOT', 'RELEASE')),
    status TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    verification_status TEXT NOT NULL DEFAULT 'NOT_VERIFIED',
    check_status TEXT,
    last_checked_at TIMESTAMPTZ,
    last_check_error_code TEXT,
    check_order BIGINT NOT NULL DEFAULT 0,
    check_started_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    archived_at TIMESTAMPTZ,
    CHECK ((status = 'INACTIVE') = (archived_at IS NOT NULL)),
    CHECK ((
        (verification_status = 'NOT_VERIFIED' AND check_status IS NULL AND last_checked_at IS NULL AND last_check_error_code IS NULL)
        OR (verification_status = 'VERIFIED' AND check_status = 'SUCCESS' AND last_checked_at IS NOT NULL AND last_check_error_code IS NULL)
        OR (verification_status = 'CHECK_FAILED' AND check_status IN ('DEGRADED', 'UNREACHABLE') AND last_checked_at IS NOT NULL AND last_check_error_code IS NOT NULL)
    ) IS TRUE)
);

CREATE UNIQUE INDEX nexus_repository_active_name ON nexus_repository (nexus_connection_id, name) WHERE status = 'ACTIVE';
CREATE UNIQUE INDEX nexus_repository_identity ON nexus_repository (nexus_connection_id, name, type);

CREATE TABLE nexus_operation (
    id UUID PRIMARY KEY,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'COMMITTED', 'REJECTED')),
    resource_id UUID,
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (clock_timestamp() + interval '90 seconds'),
    CHECK ((status = 'COMMITTED') = (resource_id IS NOT NULL))
);
