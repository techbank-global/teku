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

import java.util.Map;
import java.util.Optional;
import org.apache.tuweni.bytes.Bytes;
import tech.pegasys.teku.bls.BLSSignatureVerifier;
import tech.pegasys.teku.ethereum.execution.types.Eth1Address;
import tech.pegasys.teku.infrastructure.bytes.Bytes4;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.config.builder.SpecConfigBuilder;
import tech.pegasys.teku.spec.logic.common.statetransition.blockvalidator.BatchSignatureVerifier;
import tech.pegasys.teku.spec.logic.common.statetransition.epoch.AggregateIssuancePolicy;

public interface SpecConfig extends NetworkingSpecConfig {
  // Non-configurable constants
  UInt64 GENESIS_SLOT = UInt64.ZERO;
  UInt64 GENESIS_EPOCH = UInt64.ZERO;
  UInt64 FAR_FUTURE_EPOCH = UInt64.MAX_VALUE;
  int BASIS_POINTS = 10_000;

  static SpecConfigBuilder builder() {
    return new SpecConfigBuilder();
  }

  Map<String, Object> getRawConfig();

  default boolean isBluuHaEnabled() {
    return getBluuHaVersion() != 0;
  }

  default int getBluuHaVersion() {
    return bluuHaVersion(getRawConfig());
  }

  default boolean isBluuHaBootstrap() {
    return bluuHaBootstrap(getRawConfig());
  }

  static boolean bluuHaBootstrap(final Map<String, Object> values) {
    return switch (String.valueOf(values.getOrDefault("BLUU_HA_BOOTSTRAP", false))) {
      case "true" -> true;
      case "false" -> false;
      default -> throw new IllegalArgumentException("BLUU_HA_BOOTSTRAP must be true or false");
    };
  }

  static int bluuHaVersion(final Map<String, Object> values) {
    if (!values.containsKey("BLUU_HA_VERSION")) {
      return 0;
    }
    return switch (String.valueOf(values.get("BLUU_HA_VERSION"))) {
      case "1" -> 1;
      case "2" -> 2;
      default -> throw new IllegalArgumentException("BLUU_HA_VERSION must be 1 or 2");
    };
  }

  /**
   * Exact BLS validator deposit for a fresh Bluu chain, in gwei. Absent on Ethereum configs.
   * 1_000_000 tokens at 18 decimals is 1_000_000_000_000_000 gwei.
   */
  static Optional<UInt64> bluuValidatorStakeGwei(final Map<String, Object> values) {
    if (!values.containsKey("BLUU_VALIDATOR_STAKE_GWEI")) {
      return Optional.empty();
    }
    final String raw = String.valueOf(values.get("BLUU_VALIDATOR_STAKE_GWEI"));
    if (!"1000000000000000".equals(raw)) {
      throw new IllegalArgumentException(
          "BLUU_VALIDATOR_STAKE_GWEI must be 1000000000000000");
    }
    return Optional.of(UInt64.valueOf(raw));
  }

  /** Returns the explicitly configured aggregate issuance policy, or empty for vanilla chains. */
  default Optional<AggregateIssuancePolicy> getAggregateIssuancePolicy() {
    return AggregateIssuancePolicy.fromRawConfig(getRawConfig());
  }

  // Config: Genesis
  int getMinGenesisActiveValidatorCount();

  UInt64 getMinGenesisTime();

  Bytes4 getGenesisForkVersion();

  UInt64 getGenesisDelay();

  Bytes4 getAltairForkVersion();

  UInt64 getAltairForkEpoch();

  Bytes4 getBellatrixForkVersion();

  UInt64 getBellatrixForkEpoch();

  Bytes4 getCapellaForkVersion();

  UInt64 getCapellaForkEpoch();

  Bytes4 getDenebForkVersion();

  UInt64 getDenebForkEpoch();

  Bytes4 getElectraForkVersion();

  UInt64 getElectraForkEpoch();

  Bytes4 getFuluForkVersion();

  UInt64 getFuluForkEpoch();

  Bytes4 getGloasForkVersion();

  UInt64 getGloasForkEpoch();

  Bytes4 getHezeForkVersion();

  UInt64 getHezeForkEpoch();

  // Config: Time parameters
  int getSecondsPerSlot();

  int getProposerReorgCutoffBps();

  int getAttestationDueBps();

  int getAggregateDueBps();

  int getSlotDurationMillis();

  int getSecondsPerEth1Block();

  int getMinValidatorWithdrawabilityDelay();

  UInt64 getShardCommitteePeriod();

  UInt64 getEth1FollowDistance();

  // Config: Validator cycle
  UInt64 getEjectionBalance();

  int getMinPerEpochChurnLimit();

  UInt64 getMaxPerEpochActivationExitChurnLimit();

  int getChurnLimitQuotient();

  // Config: Fork choice
  int getProposerScoreBoost();

  // Config: Deposit contract
  long getDepositChainId();

  long getDepositNetworkId();

  Eth1Address getDepositContractAddress();

  // Phase0 non-configurable Misc Constants
  UInt64 getBaseRewardsPerEpoch();

  int getDepositContractTreeDepth();

  int getJustificationBitsLength();

  // Phase0 non-configurable Withdrawal prefixes Constants
  Bytes getBlsWithdrawalPrefix();

  // Phase0 Misc preset
  int getMaxCommitteesPerSlot();

  int getTargetCommitteeSize();

  int getMaxValidatorsPerCommittee();

  default long getMaxValidatorsPerAttestation() {
    return getMaxValidatorsPerCommittee();
  }

  int getShuffleRoundCount();

  UInt64 getHysteresisQuotient();

  UInt64 getHysteresisDownwardMultiplier();

  UInt64 getHysteresisUpwardMultiplier();

  // Phase0 Gwei values preset
  UInt64 getMinDepositAmount();

  UInt64 getMaxEffectiveBalance();

  UInt64 getEffectiveBalanceIncrement();

  // Phase0 Time parameters preset
  int getMinAttestationInclusionDelay();

  int getSlotsPerEpoch();

  /** Returns integerSquareRoot(getSlotsPerEpoch()) but with the benefit of precalculating. */
  long getSquareRootSlotsPerEpoch();

  int getMinSeedLookahead();

  int getMaxSeedLookahead();

  UInt64 getMinEpochsToInactivityPenalty();

  int getEpochsPerEth1VotingPeriod();

  int getSlotsPerHistoricalRoot();

  // Phase0 State list lengths preset
  int getEpochsPerHistoricalVector();

  int getEpochsPerSlashingsVector();

  int getHistoricalRootsLimit();

  long getValidatorRegistryLimit();

  // Phase0 Rewards and penalties preset
  int getBaseRewardFactor();

  int getWhistleblowerRewardQuotient();

  UInt64 getProposerRewardQuotient();

  UInt64 getInactivityPenaltyQuotient();

  int getMinSlashingPenaltyQuotient();

  int getProportionalSlashingMultiplier();

  // Phase0 Max operations per block preset
  int getMaxProposerSlashings();

  int getMaxAttesterSlashings();

  int getMaxAttestations();

  int getMaxDeposits();

  int getMaxVoluntaryExits();

  // Misc
  int getReorgMaxEpochsSinceFinalization();

  int getReorgHeadWeightThreshold();

  int getReorgParentWeightThreshold();

  // Ephemery
  default Optional<UInt64> getEphemeryResetPeriod() {
    return Optional.empty();
  }

  // Casters
  default Optional<SpecConfigAltair> toVersionAltair() {
    return Optional.empty();
  }

  default Optional<SpecConfigBellatrix> toVersionBellatrix() {
    return Optional.empty();
  }

  default Optional<SpecConfigCapella> toVersionCapella() {
    return Optional.empty();
  }

  default Optional<SpecConfigDeneb> toVersionDeneb() {
    return Optional.empty();
  }

  default Optional<SpecConfigElectra> toVersionElectra() {
    return Optional.empty();
  }

  default Optional<SpecConfigFulu> toVersionFulu() {
    return Optional.empty();
  }

  default Optional<SpecConfigGloas> toVersionGloas() {
    return Optional.empty();
  }

  default Optional<SpecConfigHeze> toVersionHeze() {
    return Optional.empty();
  }

  SpecMilestone getMilestone();

  BLSSignatureVerifier getBLSSignatureVerifier();

  BatchSignatureVerifier createBatchSignatureVerifier();
}
