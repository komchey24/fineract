-- =====================================================================================
-- Disbursements By Loan Officer (excl. payoff & fee)
--
-- One row per loan officer for a date range, plus a grand-total row:
--   * number of disbursements and gross amount disbursed
--   * payoff  — part of a disbursement used to close the same client's old loan on the
--               same day (same definition as the "Repayments By Date" exclusion)
--   * fee     — disbursement fees withheld at payout (REPAYMENT_AT_DISBURSEMENT, type 5)
--   * net     — disbursed − payoff − fee, i.e. cash actually handed to clients
--
-- Parameters (all already seeded in stretchy_parameter — nothing new to create):
--   id 5  OfficeIdSelectOne        -> ${officeId}        Office (parent of the officer list)
--   id 6  loanOfficerIdSelectAll   -> ${loanOfficerId}   Loan Officer  (-1 = all)
--   id 1  startDateSelect          -> ${startDate}       From date
--   id 2  endDateSelect            -> ${endDate}         To date
--   ${currentUserHierarchy} is injected by the server, not registered as a parameter.
--
-- Over the API:
--   ?R_officeId=1&R_loanOfficerId=-1&R_startDate=2026-11-01&R_endDate=2026-11-30
--
-- Column headers (Khmer):
--   ល.រ No. | មន្ត្រីឥណទាន Loan officer | ចំនួនកម្ចី No. of loans
--   ប្រាក់កម្ចីបានផ្តល់ Amount disbursed | បង់ផ្តាច់ Payoff | កម្រៃដកប្រាក់ Disbursement fee
--   ប្រាក់ផ្តល់សុទ្ធ Net disbursed
--
-- Notes:
--   * Disbursement = transaction_type_enum 1, non-reversed, by actual transaction date.
--   * Payoff = non-reversed repayments (2, 8, 28) on another loan of the same client,
--     posted on the disbursement date, where that loan closed on that date. Taken at
--     mlt.amount (full amount settled, incl. charges), since it all came out of the new loan.
--   * If a client gets two disbursements on the same day, the payoff is deducted once,
--     from the first one, so it is never double-counted.
--   * Disbursement fee = non-reversed type-5 transactions (charges with charge_time_enum 1)
--     on the disbursed loan, on the disbursement date — same definition as the
--     "EOD Collection By Loan Officer (Excl. Disbursement Fee)" report. Deducted once per
--     loan per day, even if that loan has two tranches disbursed that day.
--   * Loan officer = officer holding the NEW loan on the disbursement date
--     (m_loan_officer_assignment_history), falling back to the current officer.
--   * Single-currency assumption: amounts are summed across currencies.
--
-- PostgreSQL only. Run against the tenant DB.
-- =====================================================================================


-- 1. The report -------------------------------------------------------------
INSERT INTO stretchy_report
    (report_name, report_type, report_subtype, report_category,
     description, core_report, use_report, self_service_user_report, report_sql)
VALUES
    ('Disbursements By Loan Officer (excl. payoff & fee)', 'Table', NULL, 'Loan',
     'Disbursed amount per loan officer for a date range, net of same-day payoffs of the client''s old loan and disbursement fees',
     false, true, false,
$rpt$
WITH ds AS (
    SELECT
        mlt.id                                       AS tx_id,
        mlt.transaction_date                         AS tx_date,
        ml.id                                        AS loan_id,
        ml.client_id,
        COALESCE(mlt.amount, 0)                      AS amount,
        COALESCE(ms.display_name, '-')               AS loan_officer,
        -- first disbursement of the client that day takes the payoff deduction
        ROW_NUMBER() OVER (PARTITION BY ml.client_id, mlt.transaction_date ORDER BY mlt.id) AS rn,
        -- first disbursement of the loan that day takes the fee deduction
        ROW_NUMBER() OVER (PARTITION BY ml.id, mlt.transaction_date ORDER BY mlt.id) AS rn_loan
    FROM m_loan_transaction mlt
    JOIN m_loan   ml     ON ml.id = mlt.loan_id
    JOIN m_office ounder ON ounder.id = mlt.office_id
    JOIN m_office mo     ON ounder.hierarchy LIKE CONCAT(mo.hierarchy, '%')
    -- officer holding the loan on the disbursement date; loans with no history row fall back to the current officer
    LEFT JOIN LATERAL (
        SELECT h.loan_officer_id
        FROM m_loan_officer_assignment_history h
        WHERE h.loan_id = ml.id
          AND h.start_date <= mlt.transaction_date
          AND (h.end_date IS NULL OR h.end_date > mlt.transaction_date)
        ORDER BY h.start_date DESC, h.id DESC
        LIMIT 1
    ) oh ON true
    LEFT JOIN m_staff  ms ON ms.id = COALESCE(oh.loan_officer_id, ml.loan_officer_id)
    WHERE mo.id = ${officeId}
      AND ounder.hierarchy LIKE CONCAT('${currentUserHierarchy}', '%')
      AND (COALESCE(oh.loan_officer_id, ml.loan_officer_id, -10) = ${loanOfficerId} OR ${loanOfficerId} = -1)
      AND mlt.is_reversed = false
      AND mlt.transaction_type_enum = 1
      AND mlt.transaction_date BETWEEN '${startDate}'::date AND '${endDate}'::date
),
per_tx AS (
    SELECT
        ds.loan_officer,
        ds.amount,
        CASE WHEN ds.rn = 1 THEN COALESCE((
            SELECT SUM(rp.amount)
            FROM m_loan ol
            JOIN m_loan_transaction rp ON rp.loan_id = ol.id
            WHERE ol.client_id = ds.client_id
              AND ol.id <> ds.loan_id
              AND ol.closedon_date = ds.tx_date
              AND rp.transaction_date = ds.tx_date
              AND rp.is_reversed = false
              AND rp.transaction_type_enum IN (2, 8, 28)
        ), 0) ELSE 0 END AS payoff,
        CASE WHEN ds.rn_loan = 1 THEN COALESCE((
            SELECT SUM(f.amount)
            FROM m_loan_transaction f
            WHERE f.loan_id = ds.loan_id
              AND f.transaction_date = ds.tx_date
              AND f.is_reversed = false
              AND f.transaction_type_enum = 5
        ), 0) ELSE 0 END AS fee
    FROM ds
),
agg AS (
    SELECT loan_officer,
           COUNT(*)      AS loans,
           SUM(amount)   AS disbursed,
           SUM(payoff)   AS payoff,
           SUM(fee)      AS fee
    FROM per_tx
    GROUP BY loan_officer
)
SELECT
    ROW_NUMBER() OVER (ORDER BY loan_officer)::bigint AS "ល.រ",
    loan_officer           AS "មន្ត្រីឥណទាន",
    loans                  AS "ចំនួនកម្ចី",
    disbursed              AS "ប្រាក់កម្ចីបានផ្តល់",
    payoff                 AS "បង់ផ្តាច់",
    fee                    AS "កម្រៃដកប្រាក់",
    disbursed - payoff - fee AS "ប្រាក់ផ្តល់សុទ្ធ"
FROM agg
UNION ALL
SELECT
    NULL::bigint, 'សរុប',
    COALESCE(SUM(loans), 0),
    COALESCE(SUM(disbursed), 0),
    COALESCE(SUM(payoff), 0),
    COALESCE(SUM(fee), 0),
    COALESCE(SUM(disbursed - payoff - fee), 0)
FROM agg
ORDER BY 1 NULLS LAST
$rpt$);


-- 2. Bind the parameters ----------------------------------------------------
INSERT INTO stretchy_report_parameter (report_id, parameter_id, report_parameter_name)
SELECT r.id, p.parameter_id, p.report_parameter_name
FROM stretchy_report r
CROSS JOIN (VALUES
        (5,  'officeId'),
        (6,  'loanOfficerId'),
        (1,  'startDate'),
        (2,  'endDate')
    ) AS p(parameter_id, report_parameter_name)
WHERE r.report_name = 'Disbursements By Loan Officer (excl. payoff & fee)'
  AND NOT EXISTS (
        SELECT 1 FROM stretchy_report_parameter srp
        WHERE srp.report_id = r.id AND srp.parameter_id = p.parameter_id);


-- 3. Permission (without this the report returns 403) ------------------------
INSERT INTO m_permission (grouping, code, entity_name, action_name, can_maker_checker)
SELECT 'report', 'READ_Disbursements By Loan Officer (excl. payoff & fee)',
       'Disbursements By Loan Officer (excl. payoff & fee)', 'READ', false
WHERE NOT EXISTS (
        SELECT 1 FROM m_permission WHERE code = 'READ_Disbursements By Loan Officer (excl. payoff & fee)');


-- =====================================================================================
-- Rollback
--
--   DELETE FROM stretchy_report_parameter
--    WHERE report_id = (SELECT id FROM stretchy_report
--                        WHERE report_name = 'Disbursements By Loan Officer (excl. payoff & fee)');
--   DELETE FROM stretchy_report WHERE report_name = 'Disbursements By Loan Officer (excl. payoff & fee)';
--   DELETE FROM m_permission WHERE code = 'READ_Disbursements By Loan Officer (excl. payoff & fee)';
-- =====================================================================================
