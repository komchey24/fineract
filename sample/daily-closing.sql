-- =====================================================================================
-- Daily Closing
--
-- Reconciles one business day's loan cash flows against the two funding accounts:
--   savings account id 1 = BANK account,  savings account id 2 = CASH account.
--
--   Row 1  Disbursement (excl. payoff & fee)   cash / bank / total
--   Row 2  Repayment (excl. payoff)            cash / bank / total
--   Row 3  Withdrawal  — savings 2 (cash) / savings 1 (bank) / total
--   Row 4  Deposit     — savings 2 (cash) / savings 1 (bank) / total
--   Row 5  Withdrawal − Disbursement   (non-zero = unmatched outflow, e.g. an expense)
--   Row 6  Deposit − Repayment         (non-zero = unmatched inflow)
--   Rows 5–6 carry a status: OK when the total difference is 0, otherwise MISMATCH.
--
-- Parameter (already seeded in stretchy_parameter — nothing new to create):
--   id 1009  asOnDate  -> ${asOn}   Closing date (defaults to today)
--
-- Over the API:   ?R_asOn=2026-12-01
--
-- Column headers (Khmer):
--   ល.រ No. | ការពិពណ៌នា Description | សាច់ប្រាក់ Cash | ធនាគារ Bank | សរុប Total | ស្ថានភាព Status
--
-- Definitions:
--   * Cash vs bank = m_payment_type.is_cash_payment of the transaction's payment detail.
--     A transaction with no payment type, or a non-cash one, counts as BANK.
--   * Disbursement = type 1, non-reversed, on ${asOn}; per disbursement:
--       net = amount − payoff − disbursement fee, allocated to that disbursement's channel.
--       payoff = repayments (2, 8, 28) the same day on another loan of the same client that
--                closed that day (deducted once per client per day).
--       fee    = type-5 REPAYMENT_AT_DISBURSEMENT on the same loan that day (once per loan).
--   * Repayment = types 2, 8, 28, non-reversed, on ${asOn}, full mlt.amount (principal,
--     interest, fees, penalties, overpayment = all cash received), EXCLUDING payoffs:
--     the repayment that closed a loan paid from a new loan disbursed to the same client
--     the same day (same rule as "Repayments By Date"). So the payoff deducted in row 1
--     and the payoff excluded in row 2 are the same money.
--   * Savings: deposits = type 1, withdrawals = type 2, non-reversed, on ${asOn}.
--     Fees, interest postings etc. on those accounts are not counted.
--   * No office filter: the two funding accounts serve the whole institution, so the loan
--     side covers all offices too; otherwise the check could never balance.
--
-- PostgreSQL only. Run against the tenant DB.
-- =====================================================================================


-- 1. The report -------------------------------------------------------------
INSERT INTO stretchy_report
    (report_name, report_type, report_subtype, report_category,
     description, core_report, use_report, self_service_user_report, report_sql)
VALUES
    ('Daily Closing', 'Table', NULL, 'Loan',
     'Disbursements and repayments (excl. payoff & fee) by cash/bank, reconciled against withdrawals and deposits of the bank (savings 1) and cash (savings 2) accounts',
     false, true, false,
$rpt$
WITH ds AS (
    SELECT
        mlt.id                                       AS tx_id,
        ml.id                                        AS loan_id,
        ml.client_id,
        COALESCE(mlt.amount, 0)                      AS amount,
        COALESCE(pt.is_cash_payment, false)          AS is_cash,
        -- first disbursement of the client that day takes the payoff deduction
        ROW_NUMBER() OVER (PARTITION BY ml.client_id ORDER BY mlt.id) AS rn,
        -- first disbursement of the loan that day takes the fee deduction
        ROW_NUMBER() OVER (PARTITION BY ml.id ORDER BY mlt.id)        AS rn_loan
    FROM m_loan_transaction mlt
    JOIN m_loan ml ON ml.id = mlt.loan_id
    LEFT JOIN m_payment_detail pd ON pd.id = mlt.payment_detail_id
    LEFT JOIN m_payment_type   pt ON pt.id = pd.payment_type_id
    WHERE mlt.is_reversed = false
      AND mlt.transaction_type_enum = 1
      AND mlt.transaction_date = '${asOn}'::date
),
disb AS (
    SELECT
        ds.is_cash,
        ds.amount
        - CASE WHEN ds.rn = 1 THEN COALESCE((
              SELECT SUM(rp.amount)
              FROM m_loan ol
              JOIN m_loan_transaction rp ON rp.loan_id = ol.id
              WHERE ol.client_id = ds.client_id
                AND ol.id <> ds.loan_id
                AND ol.closedon_date = '${asOn}'::date
                AND rp.transaction_date = '${asOn}'::date
                AND rp.is_reversed = false
                AND rp.transaction_type_enum IN (2, 8, 28)
          ), 0) ELSE 0 END
        - CASE WHEN ds.rn_loan = 1 THEN COALESCE((
              SELECT SUM(f.amount)
              FROM m_loan_transaction f
              WHERE f.loan_id = ds.loan_id
                AND f.transaction_date = '${asOn}'::date
                AND f.is_reversed = false
                AND f.transaction_type_enum = 5
          ), 0) ELSE 0 END                           AS net
    FROM ds
),
rp AS (
    SELECT
        COALESCE(pt.is_cash_payment, false)          AS is_cash,
        COALESCE(mlt.amount, 0)                      AS amount
    FROM m_loan_transaction mlt
    JOIN m_loan ml ON ml.id = mlt.loan_id
    LEFT JOIN m_payment_detail pd ON pd.id = mlt.payment_detail_id
    LEFT JOIN m_payment_type   pt ON pt.id = pd.payment_type_id
    WHERE mlt.is_reversed = false
      AND mlt.transaction_type_enum IN (2, 8, 28)
      AND mlt.transaction_date = '${asOn}'::date
      -- payoff: the repayment that closed this loan, paid from a new loan
      -- disbursed to the same client on the same day (no cash changes hands)
      AND NOT (
            ml.closedon_date = mlt.transaction_date
        AND EXISTS (
              SELECT 1
              FROM m_loan nl
              JOIN m_loan_transaction nd ON nd.loan_id = nl.id
              WHERE nl.client_id = ml.client_id
                AND nl.id <> ml.id
                AND nd.transaction_type_enum = 1
                AND nd.is_reversed = false
                AND nd.transaction_date = mlt.transaction_date
        )
      )
),
sv AS (
    SELECT savings_account_id, transaction_type_enum, amount
    FROM m_savings_account_transaction
    WHERE savings_account_id IN (1, 2)          -- 1 = bank, 2 = cash
      AND is_reversed = false
      AND transaction_type_enum IN (1, 2)       -- 1 deposit, 2 withdrawal
      AND transaction_date = '${asOn}'::date
),
lines AS (
    SELECT 1 AS n, 'Disbursement (excl. payoff & fee)' AS item,
           COALESCE(SUM(net) FILTER (WHERE is_cash), 0)      AS cash,
           COALESCE(SUM(net) FILTER (WHERE NOT is_cash), 0)  AS bank
    FROM disb
    UNION ALL
    SELECT 2, 'Repayment (excl. payoff)',
           COALESCE(SUM(amount) FILTER (WHERE is_cash), 0),
           COALESCE(SUM(amount) FILTER (WHERE NOT is_cash), 0)
    FROM rp
    UNION ALL
    SELECT 3, 'Withdrawal (cash = savings 2, bank = savings 1)',
           COALESCE(SUM(amount) FILTER (WHERE transaction_type_enum = 2 AND savings_account_id = 2), 0),
           COALESCE(SUM(amount) FILTER (WHERE transaction_type_enum = 2 AND savings_account_id = 1), 0)
    FROM sv
    UNION ALL
    SELECT 4, 'Deposit (cash = savings 2, bank = savings 1)',
           COALESCE(SUM(amount) FILTER (WHERE transaction_type_enum = 1 AND savings_account_id = 2), 0),
           COALESCE(SUM(amount) FILTER (WHERE transaction_type_enum = 1 AND savings_account_id = 1), 0)
    FROM sv
),
diffs AS (
    SELECT 5 AS n, 'Withdrawal − Disbursement (unmatched outflow, e.g. expense)' AS item,
           w.cash - d.cash AS cash, w.bank - d.bank AS bank
    FROM lines w JOIN lines d ON w.n = 3 AND d.n = 1
    UNION ALL
    SELECT 6, 'Deposit − Repayment (unmatched inflow)',
           p.cash - r.cash, p.bank - r.bank
    FROM lines p JOIN lines r ON p.n = 4 AND r.n = 2
)
SELECT n AS "ល.រ", item AS "ការពិពណ៌នា", cash AS "សាច់ប្រាក់", bank AS "ធនាគារ",
       cash + bank AS "សរុប", NULL::text AS "ស្ថានភាព"
FROM lines
UNION ALL
SELECT n, item, cash, bank, cash + bank,
       CASE WHEN cash + bank = 0 THEN 'OK' ELSE 'MISMATCH' END
FROM diffs
ORDER BY 1
$rpt$);


-- 2. Bind the parameter -----------------------------------------------------
INSERT INTO stretchy_report_parameter (report_id, parameter_id, report_parameter_name)
SELECT r.id, 1009, 'asOn'
FROM stretchy_report r
WHERE r.report_name = 'Daily Closing'
  AND NOT EXISTS (
        SELECT 1 FROM stretchy_report_parameter srp
        WHERE srp.report_id = r.id AND srp.parameter_id = 1009);


-- 3. Permission (without this the report returns 403) ------------------------
INSERT INTO m_permission (grouping, code, entity_name, action_name, can_maker_checker)
SELECT 'report', 'READ_Daily Closing', 'Daily Closing', 'READ', false
WHERE NOT EXISTS (SELECT 1 FROM m_permission WHERE code = 'READ_Daily Closing');


-- =====================================================================================
-- Rollback
--
--   DELETE FROM stretchy_report_parameter
--    WHERE report_id = (SELECT id FROM stretchy_report WHERE report_name = 'Daily Closing');
--   DELETE FROM stretchy_report WHERE report_name = 'Daily Closing';
--   DELETE FROM m_permission WHERE code = 'READ_Daily Closing';
-- =====================================================================================
