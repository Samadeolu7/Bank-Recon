-- V1__create_bank_feed_schema.sql
-- Creates the bank_feed schema and transactions table for the Bank-Recon service.
-- Flyway runs this once on first startup.

CREATE SCHEMA IF NOT EXISTS bank_feed;

CREATE TABLE IF NOT EXISTS bank_feed.transactions (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    bank_ref        VARCHAR(512) NOT NULL,
    amount          NUMERIC(18, 2) NOT NULL,
    bank_account_id INTEGER NOT NULL,
    value_date      DATE,
    posting_date    DATE,
    direction       VARCHAR(10),
    reference       VARCHAR(512),
    narration       TEXT,
    balance_after   NUMERIC(18, 2),
    matched         BOOLEAN DEFAULT FALSE,
    match_confidence VARCHAR(20),
    matched_gl_entry_id INTEGER,
    matched_at      TIMESTAMP WITH TIME ZONE,
    created_at      TIMESTAMP WITH TIME ZONE DEFAULT NOW(),
    CONSTRAINT uq_bank_txn_account_ref UNIQUE (bank_account_id, bank_ref)
);

CREATE INDEX IF NOT EXISTS idx_bank_txn_account_date
    ON bank_feed.transactions (bank_account_id, value_date);

CREATE INDEX IF NOT EXISTS idx_bank_txn_matched
    ON bank_feed.transactions (matched, bank_account_id);
