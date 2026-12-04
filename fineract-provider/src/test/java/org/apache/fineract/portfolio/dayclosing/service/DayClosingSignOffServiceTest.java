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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingAmountsData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingData;
import org.junit.jupiter.api.Test;

class DayClosingSignOffServiceTest {

    private static final DayClosingAmountsData ZERO = DayClosingAmountsData.of(BigDecimal.ZERO, BigDecimal.ZERO);

    private static DayClosingData closing(final DayClosingAmountsData out, final DayClosingAmountsData in) {
        return new DayClosingData("2026-12-03", 1L, 2L, ZERO, ZERO, ZERO, ZERO, out, in, List.of());
    }

    @Test
    void balancedDayNeedsNoNote() {
        assertNull(DayClosingSignOffService.validateNote(closing(ZERO, ZERO), "  "));
    }

    @Test
    void cashBankMismatchWithZeroTotalStillNeedsNote() {
        final DayClosingAmountsData offsetting = DayClosingAmountsData.of(new BigDecimal("100"), new BigDecimal("-100"));
        assertThrows(PlatformApiDataValidationException.class,
                () -> DayClosingSignOffService.validateNote(closing(offsetting, ZERO), null));
    }

    @Test
    void mismatchWithNoteIsTrimmed() {
        final DayClosingAmountsData off = DayClosingAmountsData.of(BigDecimal.ZERO, new BigDecimal("950.00"));
        assertEquals("bank fee", DayClosingSignOffService.validateNote(closing(ZERO, off), " bank fee "));
    }

    @Test
    void noteTooLongIsRejected() {
        final String note = "x".repeat(DayClosingSignOffService.NOTE_MAX_LENGTH + 1);
        assertThrows(PlatformApiDataValidationException.class, () -> DayClosingSignOffService.validateNote(closing(ZERO, ZERO), note));
    }
}
