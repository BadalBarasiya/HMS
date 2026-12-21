CREATE TABLE organizations (
    id uuid PRIMARY KEY,
    name varchar(160) NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE TABLE hotels (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    name varchar(160) NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE INDEX hotels_organization_idx ON hotels(organization_id);
