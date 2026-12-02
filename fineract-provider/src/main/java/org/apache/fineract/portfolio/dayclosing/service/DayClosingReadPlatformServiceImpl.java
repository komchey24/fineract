/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.portfolio.dayclosing.service;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.infrastructure.configuration.api.GlobalConfigurationConstants;
import org.apache.fineract.infrastructure.configuration.service.ConfigurationReadPlatformService;
import org.apache.fineract.infrastructure.core.domain.JdbcSupport;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingAmountsData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingTransactionData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingTransactionData.Channel;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingTransactionData.Section;
import org.apache.fineract.portfolio.loanaccount.domain.LoanTransactionType;
import org.apache.fineract.portfolio.savings.SavingsAccountTransactionType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DayClosingReadPlatformServiceImpl implements DayClosingReadPlatformService {

    private static final int DISBURSEMENT = LoanTransactionType.DISBURSEMENT.getValue();
    private static final int DISBURSEMENT_FEE = LoanTransactionType.REPAYMENT_AT_DISBURSEMENT.getValue();
    private static final String REPAYMENT_TYPES = LoanTransactionType.REPAYMENT.getValue() + ", "
            + LoanTransactionType.RECOVERY_REPAYMENT.getValue() + ", " + LoanTransactionType.DOWN_PAYMENT.getValue();
    private static final int DEPOSIT = SavingsAccountTransactionType.DEPOSIT.getValue();
    private static final int WITHDRAWAL = SavingsAccountTransactionType.WITHDRAWAL.getValue();

    // Payoff = a repayment that closed a client's loan on the same day a new loan was disbursed to that client: no cash
    // moves, so it is deducted from the disbursement (once per client per day) and left out of repayments.
    // Disbursement fee (REPAYMENT_AT_DISBURSEMENT) is withheld at payout: deducted once per loan per day.
    static final String SQL = """
            with ds as (
                select t.id as tx_id, l.id as loan_id, l.account_no, l.client_id, c.display_name as client_name,
                       pt.value as payment_type, coalesce(pt.is_cash_payment, false) as is_cash, t.amount,
                       row_number() over (partition by l.client_id order by t.id) as rn_client,
                       row_number() over (partition by l.id order by t.id) as rn_loan
                from m_loan_transaction t
                join m_loan l on l.id = t.loan_id
                left join m_client c on c.id = l.client_id
                left join m_payment_detail pd on pd.id = t.payment_detail_id
                left join m_payment_type pt on pt.id = pd.payment_type_id
                where t.transaction_type_enum = %1$d and t.is_reversed = false and t.transaction_date = :date
            )
            select 'DISBURSEMENT' as section, case when ds.is_cash then 'CASH' else 'BANK' end as channel, ds.tx_id,
                   ds.loan_id as account_id, ds.account_no, ds.client_name, ds.payment_type, ds.amount as gross,
                   case when ds.rn_client = 1 then coalesce((
                       select sum(r.amount) from m_loan ol join m_loan_transaction r on r.loan_id = ol.id
                       where ol.client_id = ds.client_id and ol.id <> ds.loan_id and ol.closedon_date = :date
                         and r.transaction_date = :date and r.is_reversed = false and r.transaction_type_enum in (%3$s)), 0)
                   else 0 end as payoff,
                   case when ds.rn_loan = 1 then coalesce((
                       select sum(f.amount) from m_loan_transaction f
                       where f.loan_id = ds.loan_id and f.transaction_date = :date and f.is_reversed = false
                         and f.transaction_type_enum = %2$d), 0)
                   else 0 end as fee
            from ds
            union all
            select 'REPAYMENT', case when coalesce(pt.is_cash_payment, false) then 'CASH' else 'BANK' end, t.id,
                   l.id, l.account_no, c.display_name, pt.value, t.amount, 0, 0
            from m_loan_transaction t
            join m_loan l on l.id = t.loan_id
            left join m_client c on c.id = l.client_id
            left join m_payment_detail pd on pd.id = t.payment_detail_id
            left join m_payment_type pt on pt.id = pd.payment_type_id
            where t.transaction_type_enum in (%3$s) and t.is_reversed = false and t.transaction_date = :date
              and not (l.closedon_date = t.transaction_date and exists (
                  select 1 from m_loan nl join m_loan_transaction nd on nd.loan_id = nl.id
                  where nl.client_id = l.client_id and nl.id <> l.id and nd.transaction_type_enum = %1$d
                    and nd.is_reversed = false and nd.transaction_date = t.transaction_date))
            union all
            select case when st.transaction_type_enum = %4$d then 'DEPOSIT' else 'WITHDRAWAL' end,
                   case when st.savings_account_id = :cashAccountId then 'CASH' else 'BANK' end, st.id,
                   sa.id, sa.account_no, sc.display_name, spt.value, st.amount, 0, 0
            from m_savings_account_transaction st
            join m_savings_account sa on sa.id = st.savings_account_id
            left join m_client sc on sc.id = sa.client_id
            left join m_payment_detail spd on spd.id = st.payment_detail_id
            left join m_payment_type spt on spt.id = spd.payment_type_id
            where st.savings_account_id in (:bankAccountId, :cashAccountId) and st.is_reversed = false
              and st.transaction_type_enum in (%4$d, %5$d) and st.transaction_date = :date
            order by 1, 3
            """.formatted(DISBURSEMENT, DISBURSEMENT_FEE, REPAYMENT_TYPES, DEPOSIT, WITHDRAWAL);

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ConfigurationReadPlatformService configurationReadPlatformService;

    @Override
    public DayClosingData retrieveDayClosing(final LocalDate date) {
        final Long bankAccountId = configuredAccountId(GlobalConfigurationConstants.DAY_CLOSING_BANK_SAVINGS_ACCOUNT_ID);
        final Long cashAccountId = configuredAccountId(GlobalConfigurationConstants.DAY_CLOSING_CASH_SAVINGS_ACCOUNT_ID);
        final MapSqlParameterSource params = new MapSqlParameterSource().addValue("date", date).addValue("bankAccountId", bankAccountId)
                .addValue("cashAccountId", cashAccountId);
        final List<DayClosingTransactionData> transactions = jdbcTemplate.query(SQL, params, DayClosingReadPlatformServiceImpl::mapRow);
        return summarize(date, bankAccountId, cashAccountId, transactions);
    }

    private Long configuredAccountId(final String name) {
        final Long value = configurationReadPlatformService.retrieveGlobalConfiguration(name).getValue();
        if (value == null || value <= 0) {
            throw new GeneralPlatformDomainRuleException("error.msg.dayclosing.account.not.configured",
                    "Global configuration " + name + " must be set to a savings account id", name);
        }
        return value;
    }

    static DayClosingData summarize(final LocalDate date, final Long bankAccountId, final Long cashAccountId,
            final List<DayClosingTransactionData> transactions) {
        final DayClosingAmountsData disbursed = sum(transactions, Section.DISBURSEMENT);
        final DayClosingAmountsData repaid = sum(transactions, Section.REPAYMENT);
        final DayClosingAmountsData withdrawn = sum(transactions, Section.WITHDRAWAL);
        final DayClosingAmountsData deposited = sum(transactions, Section.DEPOSIT);
        return new DayClosingData(date.toString(), bankAccountId, cashAccountId, disbursed, repaid, withdrawn, deposited,
                withdrawn.minus(disbursed), deposited.minus(repaid), transactions);
    }

    private static DayClosingAmountsData sum(final List<DayClosingTransactionData> transactions, final Section section) {
        return DayClosingAmountsData.of(sum(transactions, section, Channel.CASH), sum(transactions, section, Channel.BANK));
    }

    private static BigDecimal sum(final List<DayClosingTransactionData> transactions, final Section section, final Channel channel) {
        return transactions.stream().filter(t -> t.section() == section && t.channel() == channel).map(DayClosingTransactionData::net)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static DayClosingTransactionData mapRow(final ResultSet rs, @SuppressWarnings("unused") final int rowNum) throws SQLException {
        final BigDecimal gross = JdbcSupport.getBigDecimalDefaultToZeroIfNull(rs, "gross");
        final BigDecimal payoff = JdbcSupport.getBigDecimalDefaultToZeroIfNull(rs, "payoff");
        final BigDecimal fee = JdbcSupport.getBigDecimalDefaultToZeroIfNull(rs, "fee");
        return new DayClosingTransactionData(Section.valueOf(rs.getString("section")), Channel.valueOf(rs.getString("channel")),
                JdbcSupport.getLong(rs, "tx_id"), JdbcSupport.getLong(rs, "account_id"), rs.getString("account_no"),
                rs.getString("client_name"), rs.getString("payment_type"), gross, payoff, fee, gross.subtract(payoff).subtract(fee));
    }
}
