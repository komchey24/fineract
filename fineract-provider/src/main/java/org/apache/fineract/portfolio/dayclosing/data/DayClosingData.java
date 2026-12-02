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
import java.util.List;

/**
 * Day-end reconciliation of loan cash flows against the bank and cash funding savings accounts. {@code date} is
 * yyyy-MM-dd; {@code outDifference = withdrawn - disbursed}, {@code inDifference = deposited - repaid} (zero when
 * matched).
 */
public record DayClosingData(String date, Long bankSavingsAccountId, Long cashSavingsAccountId, DayClosingAmountsData disbursed,
        DayClosingAmountsData repaid, DayClosingAmountsData withdrawn, DayClosingAmountsData deposited, DayClosingAmountsData outDifference,
        DayClosingAmountsData inDifference, List<DayClosingTransactionData> transactions) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
