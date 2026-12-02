-- =====================================================================================
-- Repayments By Loan Officer
--
-- Same data as "Repayments By Date" (same filters, same payoff exclusion), summed into
-- one row per loan officer, plus a grand-total row:
--   * number of repayments, principal, interest, total
--   * total split into cash and bank transfer (cash + bank = total)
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
--   ល.រ No. | មន្ត្រីឥណទាន Loan officer | ចំនួនដងបង់ No. of repayments
--   ប្រាក់ដើម Principal | ការប្រាក់ Interest | សរុប Total
--   សាច់ប្រាក់ Cash | ធនាគារ Bank transfer
--
-- Notes:
--   * Repayment = transaction types 2, 8, 28, non-reversed, by actual transaction date.
--   * Payoff excluded: the repayment that closed a loan on the day a new loan was disbursed
--     to the same client (no cash changes hands).
--   * Loan officer = officer holding the loan on the payment date
--     (m_loan_officer_assignment_history), falling back to the current officer.
--   * Cash vs bank = m_payment_type.is_cash_payment of the repayment's payment detail; no
--     payment type, or a non-cash one, counts as BANK (same rule as "Daily Closing").
--     Only principal + interest is split, so these differ from Daily Closing, which counts
--     the full amount received (fees, penalties, overpayment too).
--   * Single-currency assumption: amounts are summed across currencies.
--
-- PostgreSQL only. Run against the tenant DB.
-- =====================================================================================


-- 1. The report -------------------------------------------------------------
INSERT INTO stretchy_report
    (report_name, report_type, report_subtype, report_category,
     description, core_report, use_report, self_service_user_report, report_sql)
VALUES
    ('Repayments By Loan Officer', 'Table', NULL, 'Loan',
     'Principal and interest repaid per loan officer for a date range, split by cash and bank transfer, excluding same-day payoffs from a new loan',
     false, true, false,
$rpt$
WITH rp AS (
    SELECT
        COALESCE(ms.display_name, '-')               AS loan_officer,
        COALESCE(mlt.principal_portion_derived, 0)   AS principal,
        COALESCE(mlt.interest_portion_derived, 0)    AS interest,
        COALESCE(pt.is_cash_payment, false)          AS is_cash
    FROM m_loan_transaction mlt
    JOIN m_loan   ml     ON ml.id = mlt.loan_id
    LEFT JOIN m_payment_detail pd ON pd.id = mlt.payment_detail_id
    LEFT JOIN m_payment_type   pt ON pt.id = pd.payment_type_id
    JOIN m_office ounder ON ounder.id = mlt.office_id
    JOIN m_office mo     ON ounder.hierarchy LIKE CONCAT(mo.hierarchy, '%')
    -- officer holding the loan on the payment date; loans with no history row fall back to the current officer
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
      AND mlt.transaction_type_enum IN (2, 8, 28)
      AND mlt.transaction_date BETWEEN '${startDate}'::date AND '${endDate}'::date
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
                AND nd.transaction_type_enum = 1      -- disbursement
                AND nd.is_reversed = false
                AND nd.transaction_date = mlt.transaction_date
        )
      )
),
agg AS (
    SELECT loan_officer,
           COUNT(*)        AS repayments,
           SUM(principal)  AS principal,
           SUM(interest)   AS interest,
           SUM(CASE WHEN is_cash THEN principal + interest ELSE 0 END)     AS cash,
           SUM(CASE WHEN is_cash THEN 0 ELSE principal + interest END)     AS bank
    FROM rp
    GROUP BY loan_officer
)
SELECT
    ROW_NUMBER() OVER (ORDER BY loan_officer)::bigint AS "ល.រ",
    loan_officer           AS "មន្ត្រីឥណទាន",
    repayments             AS "ចំនួនដងបង់",
    principal              AS "ប្រាក់ដើម",
    interest               AS "ការប្រាក់",
    principal + interest   AS "សរុប",
    cash                   AS "សាច់ប្រាក់",
    bank                   AS "ធនាគារ"
FROM agg
UNION ALL
SELECT
    NULL::bigint, 'សរុប',
    COALESCE(SUM(repayments), 0),
    COALESCE(SUM(principal), 0),
    COALESCE(SUM(interest), 0),
    COALESCE(SUM(principal + interest), 0),
    COALESCE(SUM(cash), 0),
    COALESCE(SUM(bank), 0)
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
WHERE r.report_name = 'Repayments By Loan Officer'
  AND NOT EXISTS (
        SELECT 1 FROM stretchy_report_parameter srp
        WHERE srp.report_id = r.id AND srp.parameter_id = p.parameter_id);


-- 3. Permission (without this the report returns 403) ------------------------
INSERT INTO m_permission (grouping, code, entity_name, action_name, can_maker_checker)
SELECT 'report', 'READ_Repayments By Loan Officer', 'Repayments By Loan Officer', 'READ', false
WHERE NOT EXISTS (
        SELECT 1 FROM m_permission WHERE code = 'READ_Repayments By Loan Officer');


-- =====================================================================================
-- Rollback
--
--   DELETE FROM stretchy_report_parameter
--    WHERE report_id = (SELECT id FROM stretchy_report WHERE report_name = 'Repayments By Loan Officer');
--   DELETE FROM stretchy_report WHERE report_name = 'Repayments By Loan Officer';
--   DELETE FROM m_permission WHERE code = 'READ_Repayments By Loan Officer';
-- =====================================================================================
