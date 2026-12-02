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
package org.apache.fineract.portfolio.dayclosing.data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/** An amount split by funding channel; {@code total = cash + bank}. */
public record DayClosingAmountsData(BigDecimal cash, BigDecimal bank, BigDecimal total) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public static DayClosingAmountsData of(final BigDecimal cash, final BigDecimal bank) {
        return new DayClosingAmountsData(cash, bank, cash.add(bank));
    }

    public DayClosingAmountsData minus(final DayClosingAmountsData other) {
        return of(cash.subtract(other.cash), bank.subtract(other.bank));
    }
}
