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
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.serialization.FromJsonHelper;
import org.apache.fineract.infrastructure.security.service.PlatformSecurityContext;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingSignOffData;
import org.apache.fineract.portfolio.dayclosing.service.DayClosingReadPlatformService;
import org.apache.fineract.portfolio.dayclosing.service.DayClosingSignOffService;
import org.apache.fineract.useradministration.domain.AppUser;
import org.springframework.stereotype.Component;

@Path("/v1/dayclosing")
@Component
@RequiredArgsConstructor
@Tag(name = "Day Closing", description = "Day-end reconciliation of loan disbursements and repayments against the bank and cash funding savings accounts.")
public class DayClosingApiResource {

    private static final String RESOURCE_NAME_FOR_PERMISSIONS = "DAYCLOSING";

    private final PlatformSecurityContext context;
    private final DayClosingReadPlatformService dayClosingReadPlatformService;
    private final DayClosingSignOffService dayClosingSignOffService;
    private final FromJsonHelper fromJsonHelper;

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

    @GET
    @Path("signoff")
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Sign-off of a date", operationId = "retrieveDayClosingSignOff", description = "204 No Content when the date is not signed off.")
    public Response retrieveSignOff(
            @QueryParam("date") @Parameter(description = "business date, yyyy-MM-dd", required = true) final String date) {
        context.authenticatedUser().validateHasReadPermission(RESOURCE_NAME_FOR_PERMISSIONS);
        return dayClosingSignOffService.retrieve(parseDate(date)).map(Response::ok).orElseGet(Response::noContent).build();
    }

    @POST
    @Path("signoff")
    @Consumes({ MediaType.APPLICATION_JSON })
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Sign off a date", operationId = "signOffDayClosing", description = """
            Saves the day's differences with who signed off and when. Body: {"note": "..."}; note is required when any
            difference is non-zero. One sign-off per date.""")
    public DayClosingSignOffData signOff(
            @QueryParam("date") @Parameter(description = "business date, yyyy-MM-dd", required = true) final String date,
            @Parameter(hidden = true) final String apiRequestBodyAsJson) {
        final AppUser user = context.authenticatedUser();
        user.validateHasPermissionTo("SIGNOFF_" + RESOURCE_NAME_FOR_PERMISSIONS);
        final String note = StringUtils.isBlank(apiRequestBodyAsJson) ? null
                : fromJsonHelper.extractStringNamed("note", fromJsonHelper.parse(apiRequestBodyAsJson));
        return dayClosingSignOffService.signOff(parseDate(date), note, user.getId());
    }

    @DELETE
    @Path("signoff")
    @Produces({ MediaType.APPLICATION_JSON })
    @Operation(summary = "Undo the sign-off of a date", operationId = "deleteDayClosingSignOff")
    public Response deleteSignOff(
            @QueryParam("date") @Parameter(description = "business date, yyyy-MM-dd", required = true) final String date) {
        context.authenticatedUser().validateHasDeletePermission(RESOURCE_NAME_FOR_PERMISSIONS);
        dayClosingSignOffService.delete(parseDate(date));
        return Response.noContent().build();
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
