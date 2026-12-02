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
package org.apache.fineract.portfolio.dayclosing.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingData;
import org.apache.fineract.portfolio.dayclosing.service.DayClosingReadPlatformService;
import org.springframework.stereotype.Component;

@Path("/v1/dayclosing")
@Component
@RequiredArgsConstructor
@Tag(name = "Day Closing", description = "Day-end reconciliation of loan disbursements and repayments against the bank and cash funding savings accounts.")
public class DayClosingApiResource {

    private static final String RESOURCE_NAME_FOR_PERMISSIONS = "DAYCLOSING";

    private final PlatformSecurityContext context;
    private final DayClosingReadPlatformService dayClosingReadPlatformService;

    @GET
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Day closing for a date", operationId = "retrieveDayClosing", description = """
            Disbursements (net of same-day payoffs and disbursement fees) and repayments (excluding payoffs), split by cash/bank
            payment type, compared with withdrawals and deposits on the funding savings accounts set in global configuration
            day-closing-bank-savings-account-id and day-closing-cash-savings-account-id.

            Example Request:

            dayclosing?date=2026-12-01""")
    public DayClosingData retrieveDayClosing(
            @QueryParam("date") @Parameter(description = "business date, yyyy-MM-dd", required = true) final String date) {
        context.authenticatedUser().validateHasReadPermission(RESOURCE_NAME_FOR_PERMISSIONS);
        return dayClosingReadPlatformService.retrieveDayClosing(parseDate(date));
    }

    static LocalDate parseDate(final String date) {
        try {
            return LocalDate.parse(StringUtils.defaultString(date));
        } catch (final DateTimeParseException e) {
            throw new PlatformApiDataValidationException(
                    List.of(ApiParameterError.parameterError("validation.msg.dayclosing.date.invalid", "date must be yyyy-MM-dd", "date")),
                    e);
        }
    }
}
