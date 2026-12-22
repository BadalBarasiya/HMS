-- V6: email verification tokens, organization invitations and an append-only audit log.
--
-- Purely additive: three new tables. No existing table is altered and no existing row is changed,
-- so every existing user and organization membership (including ACTIVE ones) is preserved as is.

-- Safety assertion (changes no data). Memberships never carry invitations any more: an invitation is its
-- own row and becomes a membership only when the invited user accepts. The code never created INVITED
-- memberships, so none are expected. If any exist, stop here and review them instead of leaving
-- ambiguous rows behind. Flyway runs this file in one transaction, so an abort applies nothing.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM organization_memberships WHERE status = 'INVITED') THEN
        RAISE EXCEPTION 'V6 aborted: organization_memberships contains INVITED rows. Review them before migrating.';
    END IF;
END
$$;

-- ---------------------------------------------------------------------------------------------------
-- Email verification. Only the SHA-256 hash of a token is stored; the plain token exists only in the
-- email that was sent. A token is bound to the exact address it was sent to.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE email_verification_tokens (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    email varchar(255) NOT NULL,
    token_hash varchar(64) NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    revoked_at timestamptz,
    CONSTRAINT email_verification_tokens_hash_unique UNIQUE (token_hash),
    CONSTRAINT email_verification_tokens_hash_format CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT email_verification_tokens_email_lowercase CHECK (email = lower(email)),
    CONSTRAINT email_verification_tokens_expiry_after_creation CHECK (expires_at > created_at),
    CONSTRAINT email_verification_tokens_single_outcome CHECK (used_at IS NULL OR revoked_at IS NULL)
);

CREATE INDEX email_verification_tokens_user_idx ON email_verification_tokens (user_id, created_at);

-- ---------------------------------------------------------------------------------------------------
-- Organization invitations. One row per invitation. expires_at is the only authority on expiry: a row
-- stored as PENDING whose expires_at has passed is expired. EXPIRED is a lazily written marker that
-- frees the one-pending-invitation slot; nothing depends on it being written.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE organization_invitations (
    id uuid PRIMARY KEY,
    organization_id uuid NOT NULL REFERENCES organizations(id),
    invited_user_id uuid NOT NULL REFERENCES users(id),
    invited_email varchar(255) NOT NULL,
    role varchar(32) NOT NULL,
    status varchar(16) NOT NULL,
    invited_by_user_id uuid NOT NULL REFERENCES users(id),
    created_at timestamptz NOT NULL,
    last_sent_at timestamptz NOT NULL,
    send_count integer NOT NULL,
    expires_at timestamptz NOT NULL,
    closed_at timestamptz,
    cancelled_by_user_id uuid REFERENCES users(id),
    membership_id uuid REFERENCES organization_memberships(id) ON DELETE SET NULL,
    updated_at timestamptz NOT NULL,
    CONSTRAINT organization_invitations_role_check
        CHECK (role IN ('ORGANIZATION_OWNER', 'ORGANIZATION_ADMIN', 'ORGANIZATION_MEMBER')),
    CONSTRAINT organization_invitations_status_check
        CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT organization_invitations_email_lowercase CHECK (invited_email = lower(invited_email)),
    CONSTRAINT organization_invitations_send_count_positive CHECK (send_count >= 1),
    CONSTRAINT organization_invitations_sent_after_created CHECK (last_sent_at >= created_at),
    CONSTRAINT organization_invitations_expiry_after_send CHECK (expires_at > last_sent_at),
    -- closed_at is set exactly when the invitation was accepted, declined or cancelled.
    CONSTRAINT organization_invitations_closed_consistency
        CHECK ((status IN ('ACCEPTED', 'DECLINED', 'CANCELLED')) = (closed_at IS NOT NULL)),
    CONSTRAINT organization_invitations_cancelled_by_consistency
        CHECK ((status = 'CANCELLED') = (cancelled_by_user_id IS NOT NULL)),
    -- Database backstop: an invitation can never be recorded as accepted at or after its expiry.
    CONSTRAINT organization_invitations_accepted_before_expiry
        CHECK (status <> 'ACCEPTED' OR closed_at < expires_at),
    CONSTRAINT organization_invitations_membership_only_when_accepted
        CHECK (membership_id IS NULL OR status = 'ACCEPTED')
);

-- At most one PENDING invitation per user per organization (duplicate prevention).
CREATE UNIQUE INDEX organization_invitations_one_pending_idx
    ON organization_invitations (organization_id, invited_user_id)
    WHERE status = 'PENDING';

-- "My invitations" lookups.
CREATE INDEX organization_invitations_invitee_pending_idx
    ON organization_invitations (invited_user_id)
    WHERE status = 'PENDING';

-- Manager listings and history per organization.
CREATE INDEX organization_invitations_org_created_idx
    ON organization_invitations (organization_id, created_at);

-- ---------------------------------------------------------------------------------------------------
-- Append-only audit log. Generic on purpose: invitations now, platform administration later.
-- details holds a small JSON object and must never contain tokens, token hashes or email addresses.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE audit_events (
    id uuid PRIMARY KEY,
    occurred_at timestamptz NOT NULL,
    actor_user_id uuid REFERENCES users(id),
    action varchar(48) NOT NULL,
    organization_id uuid REFERENCES organizations(id),
    subject_type varchar(32) NOT NULL,
    subject_id uuid NOT NULL,
    details jsonb,
    CONSTRAINT audit_events_action_format CHECK (action ~ '^[A-Z][A-Z_]*$'),
    CONSTRAINT audit_events_subject_type_format CHECK (subject_type ~ '^[A-Z][A-Z_]*$'),
    CONSTRAINT audit_events_details_object CHECK (details IS NULL OR jsonb_typeof(details) = 'object')
);

CREATE INDEX audit_events_subject_idx ON audit_events (subject_type, subject_id, occurred_at);
CREATE INDEX audit_events_organization_idx ON audit_events (organization_id, occurred_at);

-- Rows can be added but never changed or removed. (TRUNCATE is not covered by this trigger.)
CREATE FUNCTION audit_events_reject_change() RETURNS trigger
    LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'audit_events is append-only';
END
$$;

CREATE TRIGGER audit_events_append_only
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION audit_events_reject_change();
