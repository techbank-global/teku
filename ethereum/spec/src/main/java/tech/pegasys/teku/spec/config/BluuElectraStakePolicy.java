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

package tech.pegasys.teku.spec.config;

import static com.google.common.base.Preconditions.checkArgument;
import static tech.pegasys.teku.spec.config.SpecConfig.FAR_FUTURE_EPOCH;
import static tech.pegasys.teku.spec.constants.WithdrawalPrefixes.BLS_WITHDRAWAL_BYTE;
import static tech.pegasys.teku.spec.constants.WithdrawalPrefixes.COMPOUNDING_WITHDRAWAL_BYTE;
import static tech.pegasys.teku.spec.constants.WithdrawalPrefixes.ETH1_ADDRESS_WITHDRAWAL_BYTE;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.tuweni.bytes.Bytes32;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;

/** Whole-validator churn settings for the fresh Electra rehearsal only. */
public record BluuElectraStakePolicy(UInt64 stake, int entriesPerEpoch, int exitsPerEpoch) {
  public static final String ENTRY = "BLUU_REHEARSAL_ENTRY_VALIDATORS_PER_EPOCH";
  public static final String EXIT = "BLUU_REHEARSAL_EXIT_VALIDATORS_PER_EPOCH";
  public static final List<String> CONFIG_KEYS = List.of(ENTRY, EXIT);

  public static Optional<BluuElectraStakePolicy> fromConfig(final SpecConfigElectra config) {
    final Map<String, Object> values = config.getRawConfig();
    final Optional<UInt64> amount = SpecConfig.bluuValidatorStakeGwei(values);
    final boolean hasChurn = CONFIG_KEYS.stream().anyMatch(values::containsKey);
    if (!hasChurn && (amount.isEmpty() || config.getElectraForkEpoch().equals(FAR_FUTURE_EPOCH))) {
      return Optional.empty();
    }
    checkArgument(amount.isPresent(), "Rehearsal churn requires BLUU_VALIDATOR_STAKE_GWEI");
    checkArgument(
        config.getElectraForkEpoch().isZero()
            && config.getFuluForkEpoch().equals(FAR_FUTURE_EPOCH)
            && config.getGloasForkEpoch().equals(FAR_FUTURE_EPOCH)
            && config.getHezeForkEpoch().equals(FAR_FUTURE_EPOCH),
        "Bluu Electra stake requires Electra genesis and no subsequent fork");
    final UInt64 stake = amount.orElseThrow();
    checkArgument(
        config.getMaxEffectiveBalance().equals(stake)
            && config.getMinActivationBalance().equals(stake)
            && config.getMaxEffectiveBalanceElectra().equals(stake)
            && stake.mod(config.getEffectiveBalanceIncrement()).isZero(),
        "Bluu Electra stake must equal MAX_EFFECTIVE_BALANCE, MIN_ACTIVATION_BALANCE and "
            + "MAX_EFFECTIVE_BALANCE_ELECTRA and be a multiple of EFFECTIVE_BALANCE_INCREMENT");
    checkArgument(
        config.getEjectionBalance().isLessThan(stake),
        "EJECTION_BALANCE must be below the full Bluu stake");
    final int entries = positiveUnits(values, ENTRY);
    final int exits = positiveUnits(values, EXIT);
    checkArgument(
        entries <= config.getMaxPendingDepositsPerEpoch(),
        "%s cannot exceed MAX_PENDING_DEPOSITS_PER_EPOCH",
        ENTRY);
    return Optional.of(new BluuElectraStakePolicy(stake, entries, exits));
  }

  private static int positiveUnits(final Map<String, Object> values, final String key) {
    final String units = String.valueOf(values.get(key));
    checkArgument(units.matches("[1-9][0-9]*"), "%s must be a positive whole validator count", key);
    try {
      return Integer.parseInt(units);
    } catch (final NumberFormatException e) {
      throw new IllegalArgumentException(key + " exceeds the positive integer range", e);
    }
  }

  public boolean permits(final UInt64 amount, final Bytes32 credentials) {
    if (!stake.equals(amount)) {
      return false;
    }
    final byte prefix = credentials.get(0);
    if (prefix == BLS_WITHDRAWAL_BYTE) {
      return true;
    }
    return (prefix == ETH1_ADDRESS_WITHDRAWAL_BYTE || prefix == COMPOUNDING_WITHDRAWAL_BYTE)
        && credentials.slice(1, 11).isZero();
  }
}
