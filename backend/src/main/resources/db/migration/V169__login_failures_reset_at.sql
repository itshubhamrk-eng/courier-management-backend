-- An admin's "Reset sign-in attempts" on a user. Failed sign-ins before this moment no longer
-- count toward the email+IP sign-in block (LoginAttemptService); the login_history rows
-- themselves are kept as the audit trail.
ALTER TABLE users
    ADD COLUMN login_failures_reset_at TIMESTAMP(6) NULL AFTER locked_until;
