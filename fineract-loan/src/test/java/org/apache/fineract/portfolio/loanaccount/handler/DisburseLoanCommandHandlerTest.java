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
package org.apache.fineract.portfolio.loanaccount.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.gson.JsonElement;
import java.math.BigDecimal;
import java.util.Optional;
import org.apache.fineract.infrastructure.DataIntegrityErrorHandler;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.infrastructure.core.serialization.FromJsonHelper;
import org.apache.fineract.portfolio.charge.domain.Charge;
import org.apache.fineract.portfolio.charge.domain.ChargeRepository;
import org.apache.fineract.portfolio.loanaccount.domain.Loan;
import org.apache.fineract.portfolio.loanaccount.domain.LoanRepositoryWrapper;
import org.apache.fineract.portfolio.loanaccount.service.LoanChargeWritePlatformService;
import org.apache.fineract.portfolio.loanaccount.service.LoanWritePlatformService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class DisburseLoanCommandHandlerTest {

    private static final Long NEW_LOAN_ID = 20L;
    private static final Long OLD_LOAN_ID = 10L;

    private final FromJsonHelper fromJsonHelper = new FromJsonHelper();
    private LoanWritePlatformService loanWritePlatformService;
    private LoanChargeWritePlatformService loanChargeWritePlatformService;
    private ChargeRepository chargeRepository;
    private DisburseLoanCommandHandler handler;

    @BeforeEach
    void setUp() {
        loanWritePlatformService = mock(LoanWritePlatformService.class);
        loanChargeWritePlatformService = mock(LoanChargeWritePlatformService.class);
        chargeRepository = mock(ChargeRepository.class);
        LoanRepositoryWrapper loanRepositoryWrapper = mock(LoanRepositoryWrapper.class);
        Loan oldLoan = mock(Loan.class);
        when(oldLoan.getCurrencyCode()).thenReturn("KHR");
        when(loanRepositoryWrapper.findOneWithNotFoundDetection(OLD_LOAN_ID)).thenReturn(oldLoan);
        handler = new DisburseLoanCommandHandler(loanWritePlatformService, mock(DataIntegrityErrorHandler.class),
                loanChargeWritePlatformService, chargeRepository, loanRepositoryWrapper, fromJsonHelper);
    }

    @Test
    void payoffChargeIsAddedToOldLoanBeforeDisbursing() {
        Charge charge = mock(Charge.class);
        when(charge.getId()).thenReturn(7L);
        when(chargeRepository.findFirstByNameAndCurrencyCodeAndChargeAppliesToAndChargeTimeTypeAndActiveTrueAndDeletedFalse(
                eq("Payoff Charge"), eq("KHR"), anyInt(), anyInt())).thenReturn(Optional.of(charge));

        JsonCommand command = command("\"loanIdToClose\": 10, \"payoffChargeAmount\": 5000");
        handler.processCommand(command);

        ArgumentCaptor<JsonCommand> chargeCommand = ArgumentCaptor.forClass(JsonCommand.class);
        InOrder order = inOrder(loanChargeWritePlatformService, loanWritePlatformService);
        order.verify(loanChargeWritePlatformService).addLoanCharge(eq(OLD_LOAN_ID), chargeCommand.capture());
        order.verify(loanWritePlatformService).disburseLoan(NEW_LOAN_ID, command, false);

        JsonCommand added = chargeCommand.getValue();
        assertThat(added.longValueOfParameterNamed("chargeId")).isEqualTo(7L);
        assertThat(added.bigDecimalValueOfParameterNamed("amount")).isEqualByComparingTo(new BigDecimal("5000"));
        assertThat(added.stringValueOfParameterNamed("dueDate")).isEqualTo("02 December 2026");
    }

    @Test
    void noPayoffChargeWhenAmountMissing() {
        JsonCommand command = command("\"loanIdToClose\": 10");
        handler.processCommand(command);

        verify(loanChargeWritePlatformService, never()).addLoanCharge(anyLong(), any());
        verify(loanWritePlatformService).disburseLoan(NEW_LOAN_ID, command, false);
    }

    @Test
    void failsWhenPayoffChargeNotConfigured() {
        when(chargeRepository.findFirstByNameAndCurrencyCodeAndChargeAppliesToAndChargeTimeTypeAndActiveTrueAndDeletedFalse(anyString(),
                anyString(), anyInt(), anyInt())).thenReturn(Optional.empty());

        JsonCommand command = command("\"loanIdToClose\": 10, \"payoffChargeAmount\": 5000");

        assertThrows(GeneralPlatformDomainRuleException.class, () -> handler.processCommand(command));
        verify(loanWritePlatformService, never()).disburseLoan(anyLong(), any(), any());
    }

    private JsonCommand command(String extraFields) {
        String json = "{\"actualDisbursementDate\": \"02 December 2026\", \"transactionAmount\": 100000, "
                + "\"locale\": \"en\", \"dateFormat\": \"dd MMMM yyyy\", " + extraFields + "}";
        JsonElement parsed = fromJsonHelper.parse(json);
        return JsonCommand.from(json, parsed, fromJsonHelper, "LOAN", NEW_LOAN_ID, null, null, null, NEW_LOAN_ID, null, null, null, null,
                null, null, null, null);
    }
}
