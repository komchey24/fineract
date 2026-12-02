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

/**
 * One transaction counted in the day closing. {@code accountId}/{@code accountNo} are the loan for DISBURSEMENT and
 * REPAYMENT, the funding savings account for WITHDRAWAL and DEPOSIT. {@code net = gross - payoff - fee}; payoff and fee
 * are only non-zero on disbursements.
 */
public record DayClosingTransactionData(Section section, Channel channel, Long transactionId, Long accountId, String accountNo,
        String clientName, String paymentTypeName, BigDecimal gross, BigDecimal payoff, BigDecimal fee,
        BigDecimal net) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public enum Section {
        DISBURSEMENT, REPAYMENT, WITHDRAWAL, DEPOSIT
    }

    public enum Channel {
        CASH, BANK
    }
}
