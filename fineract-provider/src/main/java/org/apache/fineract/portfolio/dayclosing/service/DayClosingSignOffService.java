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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.infrastructure.core.data.ApiParameterError;
import org.apache.fineract.infrastructure.core.domain.JdbcSupport;
import org.apache.fineract.infrastructure.core.exception.GeneralPlatformDomainRuleException;
import org.apache.fineract.infrastructure.core.exception.PlatformApiDataValidationException;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingAmountsData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingData;
import org.apache.fineract.portfolio.dayclosing.data.DayClosingSignOffData;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DayClosingSignOffService {

    static final int NOTE_MAX_LENGTH = 1000;

    private static final String SELECT = """
            select s.id, s.closing_date, s.out_difference_cash, s.out_difference_bank, s.in_difference_cash, s.in_difference_bank,
                   s.note, s.signed_off_by, u.username, s.signed_off_on_utc
            from m_day_closing_signoff s
            left join m_appuser u on u.id = s.signed_off_by
            where s.closing_date = :date
            """;

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final DayClosingReadPlatformService dayClosingReadPlatformService;

    public Optional<DayClosingSignOffData> retrieve(final LocalDate date) {
        return jdbcTemplate.query(SELECT, new MapSqlParameterSource("date", date), DayClosingSignOffService::mapRow).stream().findFirst();
    }

    /** Signs off {@code date}, recomputing the differences server-side so the snapshot can't be spoofed. */
    @Transactional
    public DayClosingSignOffData signOff(final LocalDate date, final String note, final Long userId) {
        if (DateUtils.isAfterBusinessDate(date)) {
            throw new GeneralPlatformDomainRuleException("error.msg.dayclosing.signoff.future.date", "Cannot sign off a future date", date);
        }
        if (retrieve(date).isPresent()) {
            throw new GeneralPlatformDomainRuleException("error.msg.dayclosing.already.signed.off", "Day closing already signed off", date);
        }
        final DayClosingData closing = dayClosingReadPlatformService.retrieveDayClosing(date);
        final String trimmedNote = validateNote(closing, note);
        jdbcTemplate.update("""
                insert into m_day_closing_signoff (closing_date, out_difference_cash, out_difference_bank, in_difference_cash,
                    in_difference_bank, note, signed_off_by, signed_off_on_utc)
                values (:date, :outCash, :outBank, :inCash, :inBank, :note, :userId, :now)
                """,
                new MapSqlParameterSource("date", date).addValue("outCash", closing.outDifference().cash())
                        .addValue("outBank", closing.outDifference().bank()).addValue("inCash", closing.inDifference().cash())
                        .addValue("inBank", closing.inDifference().bank()).addValue("note", trimmedNote).addValue("userId", userId)
                        .addValue("now", DateUtils.getAuditLocalDateTime()));
        return retrieve(date).orElseThrow();
    }

    @Transactional
    public void delete(final LocalDate date) {
        if (jdbcTemplate.update("delete from m_day_closing_signoff where closing_date = :date",
                new MapSqlParameterSource("date", date)) == 0) {
            throw new GeneralPlatformDomainRuleException("error.msg.dayclosing.not.signed.off", "Day closing is not signed off", date);
        }
    }

    /** Note is required when anything doesn't balance; returns the trimmed note or null. */
    static String validateNote(final DayClosingData closing, final String note) {
        final String trimmed = StringUtils.trimToNull(note);
        if (trimmed == null && !isBalanced(closing)) {
            throw validationError("validation.msg.dayclosing.note.required", "A note is required when the day closing does not balance");
        }
        if (trimmed != null && trimmed.length() > NOTE_MAX_LENGTH) {
            throw validationError("validation.msg.dayclosing.note.too.long", "Note must be at most " + NOTE_MAX_LENGTH + " characters");
        }
        return trimmed;
    }

    static boolean isBalanced(final DayClosingData closing) {
        return Stream.of(closing.outDifference(), closing.inDifference()).flatMap(a -> Stream.of(a.cash(), a.bank()))
                .allMatch(v -> v.compareTo(BigDecimal.ZERO) == 0);
    }

    private static PlatformApiDataValidationException validationError(final String code, final String message) {
        return new PlatformApiDataValidationException(List.of(ApiParameterError.parameterError(code, message, "note")));
    }

    private static DayClosingSignOffData mapRow(final ResultSet rs, @SuppressWarnings("unused") final int rowNum) throws SQLException {
        final LocalDateTime signedOffOn = rs.getObject("signed_off_on_utc", LocalDateTime.class);
        return new DayClosingSignOffData(JdbcSupport.getLong(rs, "id"), JdbcSupport.getLocalDate(rs, "closing_date").toString(),
                DayClosingAmountsData.of(rs.getBigDecimal("out_difference_cash"), rs.getBigDecimal("out_difference_bank")),
                DayClosingAmountsData.of(rs.getBigDecimal("in_difference_cash"), rs.getBigDecimal("in_difference_bank")),
                rs.getString("note"), JdbcSupport.getLong(rs, "signed_off_by"), rs.getString("username"),
                signedOffOn == null ? null : signedOffOn + "Z");
    }
}
