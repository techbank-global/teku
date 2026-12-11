/*
 * Copyright Consensys Software Inc., 2026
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

package tech.pegasys.teku.spec.logic.common.statetransition.epoch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;

class AggregateIssuancePolicyTest {
  static final UInt64 EL = UInt64.valueOf(4_500_000_000_000L);
  static final UInt64 CL = UInt64.valueOf(96_000_000_000L);
  static final UInt64 ALLOWANCE =
      UInt64.valueOf(
          AggregateIssuancePolicy.CAP_GWEI
              .subtract(EL.bigIntegerValue())
              .subtract(CL.bigIntegerValue()));

  static Map<String, Object> config(final long stageEpochs) {
    return Map.of(
        AggregateIssuancePolicy.ENABLED,
        true,
        AggregateIssuancePolicy.ALLOWANCE_GWEI,
        ALLOWANCE.toString(),
        AggregateIssuancePolicy.STAGE_EPOCHS,
        stageEpochs,
        AggregateIssuancePolicy.STAGE_WEIGHTS,
        "64,32,16,8,4,2,1",
        AggregateIssuancePolicy.GENESIS_EL_GWEI,
        EL.toString(),
        AggregateIssuancePolicy.GENESIS_CL_GWEI,
        CL.toString(),
        AggregateIssuancePolicy.GENESIS_EL_HASH,
        Bytes32.ZERO.toHexString());
  }

  @Test
  void calendarHalvesTenTimesThenPaysTheSameRateUntilTheCap() {
    final Map<String, Object> raw = new HashMap<>(config(1));
    raw.remove(AggregateIssuancePolicy.STAGE_EPOCHS);
    raw.remove(AggregateIssuancePolicy.STAGE_WEIGHTS);
    raw.put(AggregateIssuancePolicy.HALVING_EPOCHS, "2,4,6,8,10,12,14,16,18,20");
    raw.put(AggregateIssuancePolicy.INITIAL_EPOCH_GWEI, 1025);
    final AggregateIssuancePolicy policy = AggregateIssuancePolicy.fromRawConfig(raw).orElseThrow();
    assertThat(policy.cumulativeAllowance(UInt64.ZERO)).isEqualTo(UInt64.ZERO);
    for (int epoch = 0; epoch <= 24; epoch++) {
      // Simulate skipped payouts by keeping issued at zero throughout.
      final int halvings = Math.min(epoch / 2, 10);
      final UInt64 rate = UInt64.valueOf(1025L >> halvings);
      final UInt64 completed = UInt64.valueOf(epoch + 1);
      assertThat(policy.settlementBudget(completed, UInt64.ZERO)).isEqualTo(rate);
      assertThat(
              policy
                  .cumulativeAllowance(completed)
                  .minus(policy.cumulativeAllowance(UInt64.valueOf(epoch))))
          .isEqualTo(rate);
    }
    assertThat(policy.settlementBudget(UInt64.ONE, ALLOWANCE.minus(UInt64.ONE)))
        .isEqualTo(UInt64.ONE);
    assertThat(policy.settlementBudget(UInt64.ONE, ALLOWANCE)).isEqualTo(UInt64.ZERO);
    assertThat(policy.cumulativeAllowance(UInt64.MAX_VALUE)).isEqualTo(ALLOWANCE);
    assertThat(policy.commitment())
        .isNotEqualTo(AggregateIssuancePolicy.fromRawConfig(config(1)).orElseThrow().commitment());
    raw.put(AggregateIssuancePolicy.STAGE_EPOCHS, 1);
    assertThatThrownBy(() -> AggregateIssuancePolicy.fromRawConfig(raw))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void exactFullScheduleWithUnsignedAllowanceAndIndependentEpochOracle() {
    final AggregateIssuancePolicy policy =
        AggregateIssuancePolicy.fromRawConfig(config(1800)).orElseThrow();
    BigInteger weighted = BigInteger.ZERO;
    UInt64 previous = UInt64.ZERO;
    for (int epoch = 0; epoch < 12600; epoch++) {
      weighted = weighted.add(BigInteger.ONE.shiftLeft(6 - epoch / 1800));
      final UInt64 actual = policy.cumulativeAllowance(UInt64.valueOf(epoch + 1));
      assertThat(actual.bigIntegerValue())
          .isEqualTo(
              ALLOWANCE.bigIntegerValue().multiply(weighted).divide(BigInteger.valueOf(228600)));
      assertThat(actual.isGreaterThanOrEqualTo(previous)).isTrue();
      previous = actual;
    }
    assertThat(previous).isEqualTo(ALLOWANCE);
    assertThat(policy.cumulativeAllowance(UInt64.MAX_VALUE)).isEqualTo(ALLOWANCE);
    assertThat(policy.cumulativeAllowance(UInt64.ZERO)).isEqualTo(UInt64.ZERO);
    assertThat(ALLOWANCE.bigIntegerValue()).isGreaterThan(BigInteger.valueOf(Long.MAX_VALUE));
  }

  @Test
  void largestRemaindersSkipZerosAndBreakTiesByIndex() {
    assertThat(
            AggregateIssuancePolicy.allocate(
                UInt64.valueOf(10),
                List.of(UInt64.valueOf(3), UInt64.valueOf(3), UInt64.ZERO, UInt64.ONE)))
        .containsExactly(UInt64.valueOf(4), UInt64.valueOf(4), UInt64.ZERO, UInt64.valueOf(2));
    assertThat(AggregateIssuancePolicy.allocate(UInt64.ONE, List.of(UInt64.ONE, UInt64.ONE)))
        .containsExactly(UInt64.ONE, UInt64.ZERO);
  }

  @Test
  void zeroParticipationLeavesBudgetUnissued() {
    assertThat(AggregateIssuancePolicy.allocate(ALLOWANCE, List.of(UInt64.ZERO, UInt64.ZERO)))
        .containsExactly(UInt64.ZERO, UInt64.ZERO);
    assertThat(AggregateIssuancePolicy.allocate(ALLOWANCE, List.of())).isEmpty();
  }

  @Test
  void randomizedAllocationsConserveUnsignedBudgetAndRespectQuota() {
    final Random random = new Random(561);
    for (int sample = 0; sample < 1000; sample++) {
      final UInt64 budget = UInt64.valueOf(new BigInteger(64, random));
      final List<UInt64> weights =
          IntStream.range(0, 1 + random.nextInt(24))
              .mapToObj(i -> UInt64.valueOf(new BigInteger(64, random)))
              .toList();
      final List<UInt64> payouts = AggregateIssuancePolicy.allocate(budget, weights);
      assertThat(
              payouts.stream()
                  .map(UInt64::bigIntegerValue)
                  .reduce(BigInteger.ZERO, BigInteger::add))
          .isEqualTo(budget.bigIntegerValue());
      final BigInteger total =
          weights.stream().map(UInt64::bigIntegerValue).reduce(BigInteger.ZERO, BigInteger::add);
      for (int i = 0; i < weights.size(); i++) {
        final BigInteger floor =
            budget.bigIntegerValue().multiply(weights.get(i).bigIntegerValue()).divide(total);
        assertThat(payouts.get(i).bigIntegerValue()).isBetween(floor, floor.add(BigInteger.ONE));
      }
    }
  }

  @Test
  void absentConfigurationIsVanillaAndMalformedEnableIsRejected() {
    assertThat(AggregateIssuancePolicy.fromRawConfig(Map.of())).isEmpty();
    assertThatThrownBy(
            () ->
                AggregateIssuancePolicy.fromRawConfig(
                    Map.of(AggregateIssuancePolicy.ENABLED, "tru")))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                AggregateIssuancePolicy.fromRawConfig(
                    Map.of(AggregateIssuancePolicy.STAGE_EPOCHS, 1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsIncorrectSupplyAndOverflowingDuration() {
    assertThatThrownBy(
            () -> new AggregateIssuancePolicy(UInt64.ONE, 1800, List.of(1L), EL, CL, Bytes32.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                new AggregateIssuancePolicy(
                    ALLOWANCE, Long.MAX_VALUE, List.of(2L, 1L), EL, CL, Bytes32.ZERO))
        .isInstanceOf(ArithmeticException.class);
  }

  @Test
  void commitmentBindsScheduleAndExecutionGenesis() {
    final AggregateIssuancePolicy policy =
        AggregateIssuancePolicy.fromRawConfig(config(1800)).orElseThrow();
    assertThat(policy.commitment())
        .isNotEqualTo(AggregateIssuancePolicy.fromRawConfig(config(1)).orElseThrow().commitment());
    assertThat(policy.commitment())
        .isNotEqualTo(
            new AggregateIssuancePolicy(
                    ALLOWANCE,
                    1800,
                    List.of(64L, 32L, 16L, 8L, 4L, 2L, 1L),
                    EL,
                    CL,
                    Bytes32.fromHexStringLenient("0x01"))
                .commitment());
  }
}
