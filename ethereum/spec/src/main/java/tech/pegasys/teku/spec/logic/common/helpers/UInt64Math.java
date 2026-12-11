/*
 * Copyright (c) 2026 Consensys Incorporated. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package tech.pegasys.teku.spec.logic.common.helpers;

import tech.pegasys.teku.infrastructure.unsigned.UInt64;

/** Exact arithmetic where consensus ratios can have intermediates wider than uint64. */
public final class UInt64Math {
  private UInt64Math() {}

  public static UInt64 multiplyDivide(
      final UInt64 value, final UInt64 factor, final UInt64 divisor) {
    final long valueBits = value.longValue();
    final long factorBits = factor.longValue();
    if (Math.unsignedMultiplyHigh(valueBits, factorBits) == 0) {
      return UInt64.fromLongBits(valueBits * factorBits).dividedBy(divisor);
    }
    return UInt64.valueOf(
        value
            .bigIntegerValue()
            .multiply(factor.bigIntegerValue())
            .divide(divisor.bigIntegerValue()));
  }

  public static int compareProducts(
      final UInt64 a, final UInt64 b, final UInt64 c, final UInt64 d) {
    final long aBits = a.longValue();
    final long bBits = b.longValue();
    final long cBits = c.longValue();
    final long dBits = d.longValue();
    final int high =
        Long.compareUnsigned(
            Math.unsignedMultiplyHigh(aBits, bBits), Math.unsignedMultiplyHigh(cBits, dBits));
    // These are the low words of the exact products. Compare only if high words match.
    return high == 0 ? Long.compareUnsigned(aBits * bBits, cBits * dBits) : high;
  }
}
