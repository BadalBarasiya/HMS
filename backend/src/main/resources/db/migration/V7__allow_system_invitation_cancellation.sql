-- V7: allow an invitation to be cancelled by the system.
--
-- V6 required cancelled_by_user_id to be set whenever an invitation is CANCELLED. That cannot describe a
-- cancellation the system performs itself (for example when the person who sent an invitation has lost the
-- right to invite before it is accepted): recording the invitee or any other user would be false.
--
-- Meaning after V7:
--   * CANCELLED with cancelled_by_user_id set   = a user cancelled it (the application always records who).
--   * CANCELLED with cancelled_by_user_id NULL  = the system cancelled it.
--   * Any other status never has a cancelling user.
-- closed_at is still required for CANCELLED by organization_invitations_closed_consistency (untouched).
--
-- Only one CHECK constraint is replaced. No column, row, index or other constraint is changed, and every
-- existing row already satisfies the new rule: V6 allowed a cancelling user only on CANCELLED rows.
-- Flyway runs this file in one transaction, so a failure applies nothing.

ALTER TABLE organization_invitations
    DROP CONSTRAINT organization_invitations_cancelled_by_consistency;

ALTER TABLE organization_invitations
    ADD CONSTRAINT organization_invitations_cancelled_by_only_when_cancelled
        CHECK (cancelled_by_user_id IS NULL OR status = 'CANCELLED');
