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

/**
 * Sign-off of a day closing: the differences as they were when signed off, the explanation (required when any
 * difference was non-zero), who signed off and when ({@code signedOffOn} is UTC, ISO-8601).
 */
public record DayClosingSignOffData(Long id, String date, DayClosingAmountsData outDifference, DayClosingAmountsData inDifference,
        String note, Long signedOffById, String signedOffBy, String signedOffOn) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
