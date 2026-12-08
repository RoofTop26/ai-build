ALTER TABLE users ADD COLUMN email_verified boolean NOT NULL DEFAULT FALSE;
UPDATE users SET email_verified = TRUE;
