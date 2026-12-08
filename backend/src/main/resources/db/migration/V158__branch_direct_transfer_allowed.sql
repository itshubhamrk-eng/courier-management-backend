-- Channel Partner branches may only send to a hub unless an admin approves direct
-- branch-to-branch (CP -> CP) transfer for them.
ALTER TABLE branches
    ADD COLUMN direct_transfer_allowed TINYINT(1) NOT NULL DEFAULT 0;
