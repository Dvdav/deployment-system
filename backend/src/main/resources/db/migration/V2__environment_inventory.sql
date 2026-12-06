CREATE TABLE environment (
    id UUID PRIMARY KEY,
    name VARCHAR(15) NOT NULL CHECK (name <> '' AND name = btrim(name)),
    environment_group VARCHAR(20) NOT NULL CHECK (environment_group IN ('DEVELOPMENT', 'TESTING', 'PRODUCTION')),
    status VARCHAR(10) NOT NULL CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    sort_order INTEGER NOT NULL CHECK (sort_order >= 0),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0)
);

CREATE UNIQUE INDEX environment_name_uq ON environment (lower(name));
CREATE INDEX environment_group_status_order_idx ON environment (environment_group, status, sort_order);

CREATE TABLE inventory_host (
    id UUID PRIMARY KEY,
    name VARCHAR(253) NOT NULL UNIQUE
);

CREATE TABLE environment_inventory_host (
    environment_id UUID NOT NULL REFERENCES environment (id) ON DELETE RESTRICT,
    inventory_host_id UUID NOT NULL REFERENCES inventory_host (id) ON DELETE RESTRICT,
    PRIMARY KEY (environment_id, inventory_host_id)
);

CREATE INDEX environment_inventory_host_host_idx ON environment_inventory_host (inventory_host_id);
