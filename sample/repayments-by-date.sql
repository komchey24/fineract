-- =====================================================================================
-- Repayments By Date — update the deployed report SQL in place.
--
-- One row per repayment in the date range with principal, interest and total, plus a
-- grand-total row. Fixes: the loan officer is now the officer who held the loan ON THE
-- PAYMENT DATE (m_loan_officer_assignment_history), not today's officer — reassigning a
-- loan used to move all its past repayments to the new officer, so the same filter gave
-- different rows on different days.
--
-- PostgreSQL only. Run against the tenant DB.
-- =====================================================================================

UPDATE stretchy_report
SET report_sql = $rpt$
WITH rp AS (
    SELECT
        mlt.id                                       AS tx_id,
        mlt.transaction_date                         AS tx_date,
        LTRIM(ml.account_no, '0')                    AS loan_acc,
        LTRIM(mc.account_no, '0')                    AS client_acc,
        COALESCE(mc.display_name, mg.display_name)   AS client_name,
        COALESCE(ms.display_name, '-')               AS loan_officer,
        COALESCE(mlt.principal_portion_derived, 0)   AS principal,
        COALESCE(mlt.interest_portion_derived, 0)    AS interest
    FROM m_loan_transaction mlt
    JOIN m_loan   ml     ON ml.id = mlt.loan_id
    JOIN m_office ounder ON ounder.id = mlt.office_id
    JOIN m_office mo     ON ounder.hierarchy LIKE CONCAT(mo.hierarchy, '%')
    LEFT JOIN m_client mc ON mc.id = ml.client_id
    LEFT JOIN m_group  mg ON mg.id = ml.group_id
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
)
SELECT
    ROW_NUMBER() OVER (ORDER BY tx_date, tx_id)::bigint AS "ល.រ",
    tx_date                AS "កាលបរិច្ឆេទ",
    loan_acc               AS "កិច្ចសន្យា",
    client_acc             AS "កូដ",
    client_name            AS "ឈ្មោះអតិថិជន",
    loan_officer           AS "មន្ត្រីឥណទាន",
    principal              AS "ប្រាក់ដើម",
    interest               AS "ការប្រាក់",
    principal + interest   AS "សរុប"
FROM rp
UNION ALL
SELECT
    NULL::bigint, NULL::date, NULL::text, NULL::text, 'សរុប', NULL::text,
    COALESCE(SUM(principal), 0),
    COALESCE(SUM(interest), 0),
    COALESCE(SUM(principal + interest), 0)
FROM rp
ORDER BY 1 NULLS LAST
$rpt$
WHERE report_name = 'Repayments By Date';
