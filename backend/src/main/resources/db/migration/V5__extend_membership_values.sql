ALTER TABLE organization_memberships
    DROP CONSTRAINT organization_memberships_role_check,
    DROP CONSTRAINT organization_memberships_status_check;

ALTER TABLE organization_memberships
    ADD CONSTRAINT organization_memberships_role_check
        CHECK (role IN ('ORGANIZATION_OWNER', 'ORGANIZATION_ADMIN', 'ORGANIZATION_MEMBER')),
    ADD CONSTRAINT organization_memberships_status_check
        CHECK (status IN ('ACTIVE', 'INACTIVE', 'INVITED', 'SUSPENDED'));
