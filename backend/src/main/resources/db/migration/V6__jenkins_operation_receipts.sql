CREATE TABLE jenkins_operation (
    id UUID PRIMARY KEY,
    status TEXT NOT NULL CHECK (status IN ('PENDING', 'COMMITTED', 'REJECTED')),
    resource_id UUID,
    expires_at TIMESTAMPTZ NOT NULL,
    CHECK ((status = 'COMMITTED') = (resource_id IS NOT NULL))
);
