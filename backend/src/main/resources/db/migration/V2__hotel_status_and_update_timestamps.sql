ALTER TABLE organizations ADD COLUMN updated_at timestamptz;
UPDATE organizations SET updated_at = created_at;
ALTER TABLE organizations ALTER COLUMN updated_at SET NOT NULL;

ALTER TABLE hotels ADD COLUMN active boolean NOT NULL DEFAULT true;
ALTER TABLE hotels ADD COLUMN updated_at timestamptz;
UPDATE hotels SET updated_at = created_at;
ALTER TABLE hotels ALTER COLUMN updated_at SET NOT NULL;
