CREATE TABLE organization_memberships (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    organization_id uuid NOT NULL REFERENCES organizations(id),
    role varchar(32) NOT NULL CHECK (role IN ('ORGANIZATION_OWNER', 'ORGANIZATION_ADMIN')),
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'INVITED', 'SUSPENDED')),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT organization_memberships_user_org_unique UNIQUE (user_id, organization_id)
);

CREATE INDEX organization_memberships_organization_idx ON organization_memberships (organization_id);
