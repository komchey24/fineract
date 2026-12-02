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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.fineract.infrastructure.configuration.api.GlobalConfigurationConstants;
import org.apache.fineract.infrastructure.configuration.data.GlobalConfigurationPropertyData;
import org.apache.fineract.infrastructure.configuration.service.ConfigurationReadPlatformService;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingAmountsData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingTransactionData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingTransactionData.Channel;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingTransactionData.Section;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

@ExtendWith(MockitoExtension.class)
class DayClosingReadPlatformServiceImplTest {

    private static final LocalDate DATE = LocalDate.of(2026, 12, 1);

    @Mock
    private NamedParameterJdbcTemplate jdbcTemplate;
    @Mock
    private ConfigurationReadPlatformService configurationReadPlatformService;
    @InjectMocks
    private DayClosingReadPlatformServiceImpl service;

    @Test
    void bindsDateAndConfiguredAccounts() {
        configure(GlobalConfigurationConstants.DAY_CLOSING_BANK_SAVINGS_ACCOUNT_ID, 1L);

        final DayClosingData data = service.retrieveDayClosing(DATE);

        final ArgumentCaptor<SqlParameterSource> params = ArgumentCaptor.forClass(SqlParameterSource.class);
        verify(jdbcTemplate).query(eq(DayClosingReadPlatformServiceImpl.SQL), params.capture(), any(RowMapper.class));
        assertEquals(DATE, params.getValue().getValue("date"));
        assertEquals(1L, params.getValue().getValue("bankAccountId"));
        assertEquals(2L, params.getValue().getValue("cashAccountId"));
        assertEquals("2026-12-01", data.date());
        assertEquals(amounts(0, 0), data.outDifference());
        assertTrue(DayClosingReadPlatformServiceImpl.SQL.contains("t.transaction_type_enum in (2, 8, 28)"));
    }

    @Test
    void failsWhenAFundingAccountIsNotConfigured() {
        configure(GlobalConfigurationConstants.DAY_CLOSING_BANK_SAVINGS_ACCOUNT_ID, null);

        assertThrows(GeneralPlatformDomainRuleException.class, () -> service.retrieveDayClosing(DATE));
    }

    @Test
    void summarizesNetAmountsByChannelAndDifferences() {
        final List<DayClosingTransactionData> transactions = List.of(
                // disbursed 1000 cash, 300 of it paid off an old loan and 50 withheld as fee -> 650 cash out
                tx(Section.DISBURSEMENT, Channel.CASH, 1000, 300, 50), //
                tx(Section.DISBURSEMENT, Channel.BANK, 500, 0, 0), //
                tx(Section.REPAYMENT, Channel.CASH, 200, 0, 0), //
                tx(Section.REPAYMENT, Channel.BANK, 100, 0, 0), //
                tx(Section.WITHDRAWAL, Channel.CASH, 700, 0, 0), //
                tx(Section.WITHDRAWAL, Channel.BANK, 500, 0, 0), //
                tx(Section.DEPOSIT, Channel.CASH, 200, 0, 0));

        final DayClosingData data = DayClosingReadPlatformServiceImpl.summarize(DATE, 1L, 2L, transactions);

        assertEquals(amounts(650, 500), data.disbursed());
        assertEquals(amounts(200, 100), data.repaid());
        assertEquals(amounts(700, 500), data.withdrawn());
        assertEquals(amounts(200, 0), data.deposited());
        assertEquals(amounts(50, 0), data.outDifference()); // 50 withdrawn in cash but not disbursed
        assertEquals(amounts(0, -100), data.inDifference()); // 100 repaid by bank but not deposited
        assertEquals(7, data.transactions().size());
    }

    @Test
    void emptyDayIsAllZero() {
        final DayClosingData data = DayClosingReadPlatformServiceImpl.summarize(DATE, 1L, 2L, List.of());

        assertEquals(amounts(0, 0), data.disbursed());
        assertEquals(amounts(0, 0), data.inDifference());
    }

    /** {@code name} gets {@code value}; every other account setting gets 2. */
    private void configure(final String name, final Long value) {
        when(configurationReadPlatformService.retrieveGlobalConfiguration(anyString())).thenAnswer(inv -> {
            final String asked = inv.getArgument(0);
            return new GlobalConfigurationPropertyData().setName(asked).setValue(name.equals(asked) ? value : Long.valueOf(2L));
        });
    }

    private static DayClosingTransactionData tx(final Section section, final Channel channel, final long gross, final long payoff,
            final long fee) {
        return new DayClosingTransactionData(section, channel, 1L, 1L, "000000001", "Client", "Cash", BigDecimal.valueOf(gross),
                BigDecimal.valueOf(payoff), BigDecimal.valueOf(fee), BigDecimal.valueOf(gross - payoff - fee));
    }

    private static DayClosingAmountsData amounts(final long cash, final long bank) {
        return DayClosingAmountsData.of(BigDecimal.valueOf(cash), BigDecimal.valueOf(bank));
    }
}
