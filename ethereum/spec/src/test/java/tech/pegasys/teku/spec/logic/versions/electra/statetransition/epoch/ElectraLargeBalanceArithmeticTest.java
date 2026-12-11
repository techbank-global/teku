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

package tech.pegasys.teku.spec.logic.versions.electra.statetransition.epoch;

import static org.assertj.core.api.Assertions.assertThat;
import static tech.pegasys.teku.infrastructure.unsigned.UInt64.ZERO;

import java.util.List;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.SpecVersion;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.config.SpecConfigAltair;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.BeaconState;
import tech.pegasys.teku.spec.logic.common.statetransition.epoch.RewardAndPenaltyDeltas;
import tech.pegasys.teku.spec.logic.common.statetransition.epoch.status.TotalBalances;
import tech.pegasys.teku.spec.logic.common.statetransition.epoch.status.ValidatorStatus;
import tech.pegasys.teku.spec.logic.common.statetransition.epoch.status.ValidatorStatuses;
import tech.pegasys.teku.spec.logic.versions.altair.helpers.BeaconStateAccessorsAltair;
import tech.pegasys.teku.spec.logic.versions.altair.helpers.MiscHelpersAltair;
import tech.pegasys.teku.spec.logic.versions.bellatrix.statetransition.epoch.RewardsAndPenaltiesCalculatorBellatrix;

class ElectraLargeBalanceArithmeticTest {
  private static final UInt64 STAKE = UInt64.valueOf(1_000_000_000_000_000L);
  private static final UInt64 ACTIVE_BALANCE = STAKE.times(9_600);
  private final SpecVersion spec = TestSpecFactory.createMinimalElectra().getGenesisSpec();
  private final BeaconState empty =
      spec.getSchemaDefinitions().getBeaconStateSchema().createEmpty();

  @Test
  void finalityDistinguishesExactTwoThirdsFromOneIncrementBelow() throws Exception {
    final UInt64 epoch = UInt64.valueOf(3);
    final UInt64 slot = spec.miscHelpers().computeStartSlotAtEpoch(epoch).increment();
    final UInt64 threshold = STAKE.times(6_400);
    final BeaconState atEpoch = empty.updated(state -> state.setSlot(slot));
    final BeaconState below =
        atEpoch.updated(
            state ->
                spec.getEpochProcessor()
                    .processJustificationAndFinalization(
                        state,
                        totals(threshold.minus(spec.getConfig().getEffectiveBalanceIncrement()))));
    final BeaconState exact =
        atEpoch.updated(
            state ->
                spec.getEpochProcessor()
                    .processJustificationAndFinalization(state, totals(threshold)));
    assertThat(below.getCurrentJustifiedCheckpoint().getEpoch()).isEqualTo(ZERO);
    assertThat(exact.getCurrentJustifiedCheckpoint().getEpoch()).isEqualTo(epoch);
  }

  @Test
  void proportionalSlashingClampsBeforeNarrowingAndChargesFullEffectiveBalance() throws Exception {
    final UInt64 withdrawable = UInt64.valueOf(spec.getConfig().getEpochsPerSlashingsVector() / 2);
    final ValidatorStatus slashed =
        new ValidatorStatus(true, false, STAKE, withdrawable, true, true, true);
    final var result =
        empty.updated(
            state -> {
              state.getBalances().appendElement(STAKE.increment());
              state.getSlashings().setElement(0, STAKE.times(7_000));
              spec.getEpochProcessor()
                  .processSlashings(state, new ValidatorStatuses(List.of(slashed), totals(ZERO)));
            });
    assertThat(result.getBalances().getElement(0)).isEqualTo(UInt64.ONE);
  }

  @Test
  void inactivityPenaltyFloorsOnlyAfterTheFullNumerator() throws Exception {
    final UInt64 score = UInt64.valueOf(20_001);
    final ValidatorStatus missedTarget =
        new ValidatorStatus(false, false, STAKE, ZERO, true, true, true);
    final var state =
        empty.updated(
            s ->
                s.toMutableVersionAltair()
                    .orElseThrow()
                    .getInactivityScores()
                    .appendElement(score));
    final var calculator =
        new RewardsAndPenaltiesCalculatorBellatrix(
            spec.getConfig().toVersionBellatrix().orElseThrow(),
            state.toVersionBellatrix().orElseThrow(),
            new ValidatorStatuses(List.of(missedTarget), totals(ZERO)),
            (MiscHelpersAltair) spec.miscHelpers(),
            (BeaconStateAccessorsAltair) spec.beaconStateAccessors());
    final var deltas = RewardAndPenaltyDeltas.aggregated(1);
    calculator.processInactivityPenaltyDeltas(deltas);
    final var denominator =
        SpecConfigAltair.required(spec.getConfig())
            .getInactivityScoreBias()
            .times(
                spec.getConfig()
                    .toVersionBellatrix()
                    .orElseThrow()
                    .getInactivityPenaltyQuotientBellatrix());
    assertThat(deltas.getDelta(0).getPenalty())
        .isEqualTo(
            UInt64.valueOf(
                STAKE
                    .bigIntegerValue()
                    .multiply(score.bigIntegerValue())
                    .divide(denominator.bigIntegerValue())));
  }

  private TotalBalances totals(final UInt64 target) {
    return new TotalBalances(
        spec.getConfig(), ACTIVE_BALANCE, ACTIVE_BALANCE, ZERO, target, ZERO, ZERO, ZERO, ZERO);
  }
}
