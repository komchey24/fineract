-- =====================================================================================
-- Disbursements By Date
--
-- One row per loan disbursement in the date range, plus a grand-total row.
-- Companion to "Repayments By Date" — same parameters, same officer attribution.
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
--   ល.រ No. | កាលបរិច្ឆេទ Date | កិច្ចសន្យា Loan | កូដ Client | ឈ្មោះអតិថិជន Client name
--   មន្ត្រីឥណទាន Loan officer | ប្រាក់កម្ចីបានផ្តល់ Amount disbursed
--
-- Notes:
--   * Disbursement = transaction_type_enum 1, non-reversed, by actual transaction date.
--   * Loan officer = the officer who held the loan ON THE DISBURSEMENT DATE
--     (m_loan_officer_assignment_history), falling back to the current officer, so
--     reassigning a loan later does not move its disbursement to another officer.
--
-- PostgreSQL only. Run against the tenant DB.
-- =====================================================================================


-- 1. The report -------------------------------------------------------------
INSERT INTO stretchy_report
    (report_name, report_type, report_subtype, report_category,
     description, core_report, use_report, self_service_user_report, report_sql)
VALUES
    ('Disbursements By Date', 'Table', NULL, 'Loan',
     'All loan disbursements within a date range, filterable by loan officer',
     false, true, false,
$rpt$
WITH ds AS (
    SELECT
        mlt.id                                       AS tx_id,
        mlt.transaction_date                         AS tx_date,
        LTRIM(ml.account_no, '0')                    AS loan_acc,
        LTRIM(mc.account_no, '0')                    AS client_acc,
        COALESCE(mc.display_name, mg.display_name)   AS client_name,
        COALESCE(ms.display_name, '-')               AS loan_officer,
        COALESCE(mlt.amount, 0)                      AS amount
    FROM m_loan_transaction mlt
    JOIN m_loan   ml     ON ml.id = mlt.loan_id
    JOIN m_office ounder ON ounder.id = mlt.office_id
    JOIN m_office mo     ON ounder.hierarchy LIKE CONCAT(mo.hierarchy, '%')
    LEFT JOIN m_client mc ON mc.id = ml.client_id
    LEFT JOIN m_group  mg ON mg.id = ml.group_id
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
)
SELECT
    ROW_NUMBER() OVER (ORDER BY tx_date, tx_id)::bigint AS "ល.រ",
    tx_date                AS "កាលបរិច្ឆេទ",
    loan_acc               AS "កិច្ចសន្យា",
    client_acc             AS "កូដ",
    client_name            AS "ឈ្មោះអតិថិជន",
    loan_officer           AS "មន្ត្រីឥណទាន",
    amount                 AS "ប្រាក់កម្ចីបានផ្តល់"
FROM ds
UNION ALL
SELECT
    NULL::bigint, NULL::date, NULL::text, NULL::text, 'សរុប', NULL::text,
    COALESCE(SUM(amount), 0)
FROM ds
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
WHERE r.report_name = 'Disbursements By Date'
  AND NOT EXISTS (
        SELECT 1 FROM stretchy_report_parameter srp
        WHERE srp.report_id = r.id AND srp.parameter_id = p.parameter_id);


-- 3. Permission (without this the report returns 403) ------------------------
INSERT INTO m_permission (grouping, code, entity_name, action_name, can_maker_checker)
SELECT 'report', 'READ_Disbursements By Date', 'Disbursements By Date', 'READ', false
WHERE NOT EXISTS (
        SELECT 1 FROM m_permission WHERE code = 'READ_Disbursements By Date');


-- =====================================================================================
-- Rollback
--
--   DELETE FROM stretchy_report_parameter
--    WHERE report_id = (SELECT id FROM stretchy_report WHERE report_name = 'Disbursements By Date');
--   DELETE FROM stretchy_report WHERE report_name = 'Disbursements By Date';
--   DELETE FROM m_permission WHERE code = 'READ_Disbursements By Date';
-- =====================================================================================
