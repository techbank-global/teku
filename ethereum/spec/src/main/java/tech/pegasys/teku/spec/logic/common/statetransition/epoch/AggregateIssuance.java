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

import static com.google.common.base.Preconditions.checkArgument;
import static tech.pegasys.teku.spec.datastructures.state.beaconstate.common.BeaconStateFields.ISSUANCE_CONFIG_COMMITMENT;
import static tech.pegasys.teku.spec.datastructures.state.beaconstate.common.BeaconStateFields.ISSUANCE_PENDING_WEIGHTS;
import static tech.pegasys.teku.spec.datastructures.state.beaconstate.common.BeaconStateFields.ISSUANCE_SETTLED_EPOCHS;
import static tech.pegasys.teku.spec.datastructures.state.beaconstate.common.BeaconStateFields.ISSUANCE_TOTAL;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import org.apache.tuweni.bytes.Bytes32;
import tech.pegasys.teku.infrastructure.ssz.collections.SszMutableUInt64List;
import tech.pegasys.teku.infrastructure.ssz.collections.SszUInt64List;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszBytes32;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszUInt64;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.BeaconState;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.MutableBeaconState;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.common.BeaconStateFields;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.versions.capella.BeaconStateCapella;

/** All reward minting is deferred to one deterministic epoch settlement, committed in SSZ. */
public final class AggregateIssuance {
  private AggregateIssuance() {}

  public static UInt64 issued(final BeaconState state) {
    return ((SszUInt64) state.get(state.getSchema().getFieldIndex(ISSUANCE_TOTAL))).get();
  }

  public static UInt64 settledEpochs(final BeaconState state) {
    return ((SszUInt64) state.get(state.getSchema().getFieldIndex(ISSUANCE_SETTLED_EPOCHS))).get();
  }

  private static void setNumber(
      final MutableBeaconState state, final BeaconStateFields field, final UInt64 number) {
    state.set(state.getSchema().getFieldIndex(field), SszUInt64.of(number));
  }

  public static SszUInt64List weights(final BeaconState state) {
    return state.getAny(state.getSchema().getFieldIndex(ISSUANCE_PENDING_WEIGHTS));
  }

  private static SszMutableUInt64List mutableWeights(final MutableBeaconState state) {
    return state.getAnyByRef(state.getSchema().getFieldIndex(ISSUANCE_PENDING_WEIGHTS));
  }

  public static void validate(final BeaconState state, final AggregateIssuancePolicy policy) {
    Bytes32 commitment =
        ((SszBytes32) state.get(state.getSchema().getFieldIndex(ISSUANCE_CONFIG_COMMITMENT))).get();
    checkArgument(
        commitment.equals(policy.commitment()), "issuance configuration commitment mismatch");
    checkArgument(
        issued(state).isLessThanOrEqualTo(policy.cumulativeAllowance(settledEpochs(state))),
        "issued supply exceeds accrued allowance");
    checkArgument(
        weights(state).size() <= state.getValidators().size(), "invalid issuance weight length");
  }

  /** Stable states must account for exactly the epochs completed at their slot. */
  public static void validateAtSlot(
      final BeaconState state, final AggregateIssuancePolicy policy, final int slotsPerEpoch) {
    validate(state, policy);
    checkArgument(
        settledEpochs(state).equals(state.getSlot().dividedBy(slotsPerEpoch)),
        "issuance settlement counter does not match state slot");
  }

  /** Called only by genesis construction; loaded states must already contain the commitment. */
  public static void initializeGenesis(
      final MutableBeaconState state, final AggregateIssuancePolicy policy) {
    checkArgument(
        state.getSlot().isZero() && issued(state).isZero() && settledEpochs(state).isZero(),
        "issuance genesis must be at slot zero with no issued rewards");
    checkGenesisSupply(state, policy);
    state.set(
        state.getSchema().getFieldIndex(ISSUANCE_CONFIG_COMMITMENT),
        SszBytes32.of(policy.commitment()));
    validate(state, policy);
  }

  public static void checkGenesisSupply(
      final BeaconState state, final AggregateIssuancePolicy policy) {
    checkArgument(
        state.getSlot().isZero() && issued(state).isZero() && settledEpochs(state).isZero(),
        "invalid issuance genesis accounting");
    checkArgument(
        weights(state).stream().allMatch(w -> w.get().isZero()), "genesis contains reward weights");
    BigInteger sum = BigInteger.ZERO;
    for (int i = 0; i < state.getBalances().size(); i++) {
      sum = sum.add(state.getBalances().getElement(i).bigIntegerValue());
    }
    checkArgument(
        sum.equals(policy.genesisClGwei().bigIntegerValue()), "consensus genesis supply mismatch");
    checkArgument(
        BeaconStateCapella.required(state)
            .getLatestExecutionPayloadHeader()
            .orElseThrow()
            .getBlockHash()
            .equals(policy.genesisElHash()),
        "execution genesis hash mismatch");
  }

  /** Deposits must use the ordinary balance movement API, never this reward-only API. */
  public static void queueReward(
      final MutableBeaconState state,
      final int index,
      final UInt64 reward,
      final AggregateIssuancePolicy policy) {
    validate(state, policy);
    checkArgument(index >= 0 && index < state.getValidators().size(), "invalid reward validator");
    if (reward.isZero() || issued(state).equals(policy.allowance())) {
      return;
    }
    SszMutableUInt64List weights = mutableWeights(state);
    while (weights.size() < state.getValidators().size()) {
      weights.appendElement(UInt64.ZERO);
    }
    weights.setElement(index, weights.getElement(index).plus(reward));
  }

  /** Carry unissued budget forward, including after the last scheduled epoch. */
  public static void settle(
      final MutableBeaconState state,
      final UInt64 completedEpochs,
      final AggregateIssuancePolicy policy) {
    validate(state, policy);
    checkArgument(
        completedEpochs.equals(settledEpochs(state).increment()),
        "issuance epochs must settle once and in order");
    List<UInt64> queued = new ArrayList<>();
    for (int i = 0; i < state.getValidators().size(); i++) {
      queued.add(i < weights(state).size() ? weights(state).getElement(i) : UInt64.ZERO);
    }
    UInt64 budget = policy.cumulativeAllowance(completedEpochs).minus(issued(state));
    List<UInt64> payouts = AggregateIssuancePolicy.allocate(budget, queued);
    UInt64 total = issued(state);
    for (int i = 0; i < payouts.size(); i++) {
      UInt64 amount = payouts.get(i);
      state.getBalances().setElement(i, state.getBalances().getElement(i).plus(amount));
      total = total.plus(amount);
    }
    SszMutableUInt64List weights = mutableWeights(state);
    for (int i = 0; i < weights.size(); i++) {
      weights.setElement(i, UInt64.ZERO);
    }
    setNumber(state, ISSUANCE_TOTAL, total);
    setNumber(state, ISSUANCE_SETTLED_EPOCHS, completedEpochs);
    validate(state, policy);
  }
}
