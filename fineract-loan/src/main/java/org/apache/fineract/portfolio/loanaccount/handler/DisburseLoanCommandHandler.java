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

import com.google.gson.JsonObject;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import org.apache.fineract.commands.annotation.CommandType;
import org.apache.fineract.commands.handler.NewCommandSourceHandler;
import org.apache.fineract.infrastructure.DataIntegrityErrorHandler;
import org.apache.fineract.infrastructure.core.api.JsonCommand;
import org.apache.fineract.infrastructure.core.data.CommandProcessingResult;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.infrastructure.core.serialization.FromJsonHelper;
import org.apache.fineract.portfolio.charge.domain.Charge;
import org.apache.fineract.portfolio.charge.domain.ChargeAppliesTo;
import org.apache.fineract.portfolio.charge.domain.ChargeRepository;
import org.apache.fineract.portfolio.charge.domain.ChargeTimeType;
import org.apache.fineract.portfolio.loanaccount.api.LoanApiConstants;
import org.apache.fineract.portfolio.loanaccount.domain.LoanRepositoryWrapper;
import org.apache.fineract.portfolio.loanaccount.service.LoanChargeWritePlatformService;
import org.apache.fineract.portfolio.loanaccount.service.LoanWritePlatformService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@CommandType(entity = "LOAN", action = "DISBURSE")
public class DisburseLoanCommandHandler implements NewCommandSourceHandler {

    private final LoanWritePlatformService writePlatformService;
    private final DataIntegrityErrorHandler dataIntegrityErrorHandler;
    private final LoanChargeWritePlatformService loanChargeWritePlatformService;
    private final ChargeRepository chargeRepository;
    private final LoanRepositoryWrapper loanRepositoryWrapper;
    private final FromJsonHelper fromApiJsonHelper;

    @Transactional
    @Override
    public CommandProcessingResult processCommand(final JsonCommand command) {

        try {
            // charge goes on first so the payoff (prepay) amount worked out during disbursement includes it
            addPayoffCharge(command);
            return this.writePlatformService.disburseLoan(command.entityId(), command, false);
        } catch (final JpaSystemException | DataIntegrityViolationException dve) {
            dataIntegrityErrorHandler.handleDataIntegrityIssues(command, dve.getMostSpecificCause(), dve, "loan.disbursement",
                    "Disbursement");
            return CommandProcessingResult.empty();
        }
    }

    private void addPayoffCharge(final JsonCommand command) {
        final Long loanIdToClose = command.longValueOfParameterNamed(LoanApiConstants.loanIdToClose);
        final BigDecimal amount = command.bigDecimalValueOfParameterNamed(LoanApiConstants.payoffChargeAmount);
        if (loanIdToClose == null || amount == null || amount.signum() <= 0) {
            return;
        }
        final String currencyCode = loanRepositoryWrapper.findOneWithNotFoundDetection(loanIdToClose).getCurrencyCode();
        final Charge charge = chargeRepository
                .findFirstByNameAndCurrencyCodeAndChargeAppliesToAndChargeTimeTypeAndActiveTrueAndDeletedFalse(
                        LoanApiConstants.PAYOFF_CHARGE_NAME, currencyCode, ChargeAppliesTo.LOAN.getValue(),
                        ChargeTimeType.SPECIFIED_DUE_DATE.getValue())
                .orElseThrow(() -> new GeneralPlatformDomainRuleException("error.msg.payoff.charge.not.configured",
                        "No active loan charge named '" + LoanApiConstants.PAYOFF_CHARGE_NAME
                                + "' with charge time 'Specified due date' in " + currencyCode
                                + ". Create it before paying off a loan with a payoff charge.",
                        currencyCode));

        final JsonObject json = new JsonObject();
        json.addProperty("chargeId", charge.getId());
        json.addProperty("amount", amount);
        json.addProperty("dueDate", command.stringValueOfParameterNamed("actualDisbursementDate"));
        json.addProperty("locale", command.locale());
        json.addProperty("dateFormat", command.dateFormat());
        final JsonCommand chargeCommand = JsonCommand.from(json.toString(), json, fromApiJsonHelper, "LOANCHARGE", loanIdToClose, null,
                null, null, loanIdToClose, null, null, null, null, null, null, null, null);
        loanChargeWritePlatformService.addLoanCharge(loanIdToClose, chargeCommand);
    }
}
