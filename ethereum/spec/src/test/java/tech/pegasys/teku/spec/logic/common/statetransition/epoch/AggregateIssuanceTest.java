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

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.bls.BLSSignature;
import tech.pegasys.teku.bls.BLSSignatureVerifier;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszByte;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.Spec;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.config.SpecConfigAltair;
import tech.pegasys.teku.spec.datastructures.blocks.blockbody.versions.altair.SyncAggregateSchema;
import tech.pegasys.teku.spec.datastructures.interop.GenesisStateBuilder;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.BeaconState;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.versions.capella.MutableBeaconStateCapella;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.versions.deneb.BeaconStateSchemaDeneb;
import tech.pegasys.teku.spec.logic.common.helpers.BeaconStateMutators;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsBellatrix;
import tech.pegasys.teku.spec.util.DataStructureUtil;

class AggregateIssuanceTest {
  private final Spec spec =
      TestSpecFactory.create(
          SpecMilestone.CAPELLA,
          Eth2Network.MINIMAL,
          builder -> builder.rawConfig(AggregateIssuancePolicyTest.config(1)));
  private final AggregateIssuancePolicy policy =
      spec.getGenesisSpecConfig().getAggregateIssuancePolicy().orElseThrow();
  private final BeaconStateMutators mutators = spec.getGenesisSpec().beaconStateMutators();
  private final UInt64 balance = UInt64.valueOf(32_000_000_000L);

  private MutableBeaconStateCapella genesis() {
    final MutableBeaconStateCapella state =
        new DataStructureUtil(spec)
            .stateBuilderCapella(3, 3)
            .slot(UInt64.ZERO)
            .balances(balance, balance, balance)
            .build()
            .createWritableCopy();
    state.setLatestExecutionPayloadHeader(
        SchemaDefinitionsBellatrix.required(spec.getGenesisSpec().getSchemaDefinitions())
            .getExecutionPayloadHeaderSchema()
            .getDefault());
    AggregateIssuance.initializeGenesis(state, policy);
    return state;
  }

  @Test
  void queuedRewardsAreCommittedAndRestoredThenSettledExactly() {
    MutableBeaconStateCapella state = genesis();
    mutators.increaseProposerBalance(state, 0, UInt64.valueOf(3));
    mutators.increaseRewardBalance(state, 1, UInt64.ONE);
    assertThat(state.getBalances().getElement(0)).isEqualTo(balance);
    state.setSlot(UInt64.ONE);
    final BeaconState saved = state.commitChanges();
    final BeaconState restored = spec.deserializeBeaconState(saved.sszSerialize());
    assertThat(restored.hashTreeRoot()).isEqualTo(saved.hashTreeRoot());
    state = restored.toVersionCapella().orElseThrow().createWritableCopy();
    AggregateIssuance.settle(state, UInt64.ONE, policy);
    final UInt64 accrued = policy.cumulativeAllowance(UInt64.ONE);
    assertThat(AggregateIssuance.issued(state)).isEqualTo(accrued);
    final List<UInt64> expected =
        AggregateIssuancePolicy.allocate(
            accrued, List.of(UInt64.valueOf(3), UInt64.ONE, UInt64.ZERO));
    for (int i = 0; i < 3; i++) {
      assertThat(state.getBalances().getElement(i)).isEqualTo(balance.plus(expected.get(i)));
      assertThat(AggregateIssuance.weights(state).getElement(i)).isEqualTo(UInt64.ZERO);
    }
  }

  @Test
  void emptyEpochCarriesAllowanceAndPenaltiesDoNotReopenCap() {
    final MutableBeaconStateCapella state = genesis();
    AggregateIssuance.settle(state, UInt64.ONE, policy);
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.ZERO);
    for (int epoch = 2; epoch <= 8; epoch++) {
      mutators.increaseRewardBalance(state, 0, UInt64.ONE);
      AggregateIssuance.settle(state, UInt64.valueOf(epoch), policy);
    }
    assertThat(AggregateIssuance.issued(state)).isEqualTo(policy.allowance());
    mutators.decreaseBalance(state, 0, UInt64.valueOf(1000));
    final UInt64 afterPenalty = state.getBalances().getElement(0);
    mutators.increaseRewardBalance(state, 0, UInt64.MAX_VALUE);
    AggregateIssuance.settle(state, UInt64.valueOf(9), policy);
    assertThat(state.getBalances().getElement(0)).isEqualTo(afterPenalty);
    assertThat(AggregateIssuance.issued(state)).isEqualTo(policy.allowance());
  }

  @Test
  void terminalUnissuedAllowanceCanSettleWhenParticipationResumes() {
    final MutableBeaconStateCapella state = genesis();
    for (int epoch = 1; epoch <= 8; epoch++) {
      AggregateIssuance.settle(state, UInt64.valueOf(epoch), policy);
    }
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.ZERO);
    mutators.increaseRewardBalance(state, 2, UInt64.ONE);
    AggregateIssuance.settle(state, UInt64.valueOf(9), policy);
    assertThat(AggregateIssuance.issued(state)).isEqualTo(policy.allowance());
    assertThat(state.getBalances().getElement(2)).isEqualTo(balance.plus(policy.allowance()));
  }

  @Test
  void balanceMovementsStayImmediateAndDoNotConsumeAllowance() {
    final MutableBeaconStateCapella state = genesis();
    mutators.increaseBalance(state, 0, UInt64.valueOf(123));
    assertThat(state.getBalances().getElement(0)).isEqualTo(balance.plus(123));
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.ZERO);
    assertThat(AggregateIssuance.weights(state)).isEmpty();
  }

  @Test
  void rejectsChangedPolicyDuplicateSettlementAndIncorrectGenesisSupply() {
    final MutableBeaconStateCapella state = genesis();
    final AggregateIssuancePolicy changed =
        AggregateIssuancePolicy.fromRawConfig(AggregateIssuancePolicyTest.config(2)).orElseThrow();
    assertThatThrownBy(() -> AggregateIssuance.queueReward(state, 0, UInt64.ONE, changed))
        .isInstanceOf(IllegalArgumentException.class);
    AggregateIssuance.settle(state, UInt64.ONE, policy);
    assertThatThrownBy(() -> AggregateIssuance.settle(state, UInt64.ONE, policy))
        .isInstanceOf(IllegalArgumentException.class);
    final MutableBeaconStateCapella tampered = genesis();
    tampered.getBalances().setElement(0, balance.plus(1));
    assertThatThrownBy(() -> spec.deserializeBeaconState(tampered.commitChanges().sszSerialize()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void vanillaCapellaSchemaIsUnchangedAndLaterForksAreRejected() {
    assertThat(
            TestSpecFactory.createMinimalCapella()
                .getGenesisSpec()
                .getSchemaDefinitions()
                .getBeaconStateSchema()
                .createEmpty()
                .getSchema()
                .getFieldsCount())
        .isEqualTo(28);
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.DENEB,
                    Eth2Network.MINIMAL,
                    builder -> builder.rawConfig(AggregateIssuancePolicyTest.config(1))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void cappedCapellaRejectsSchedulingHeze() {
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.CAPELLA,
                    Eth2Network.MINIMAL,
                    builder ->
                        builder
                            .hezeForkEpoch(UInt64.ONE)
                            .rawConfig(AggregateIssuancePolicyTest.config(1))))
        .hasMessageContaining("aggregate issuance requires")
        .hasMessageContaining("no later forks or resets");
  }

  private BeaconState realGenesis() {
    return new GenesisStateBuilder()
        .spec(spec)
        .addMockValidators(3)
        .executionPayloadHeader(
            SchemaDefinitionsBellatrix.required(spec.getGenesisSpec().getSchemaDefinitions())
                .getExecutionPayloadHeaderSchema()
                .getDefault())
        .build();
  }

  @Test
  void actualSlotEpochTransitionsSurviveRestoreAndReachCap() throws Exception {
    BeaconState state = realGenesis();
    for (int epoch = 0; epoch < 9; epoch++) {
      final int index = epoch % 3;
      state = state.updated(mutable -> mutators.increaseRewardBalance(mutable, index, UInt64.ONE));
      state = spec.processSlots(state, UInt64.valueOf((epoch + 1) * 8L));
      assertThat(AggregateIssuance.issued(state))
          .isEqualTo(policy.cumulativeAllowance(UInt64.valueOf(epoch + 1)));
      assertThat(AggregateIssuance.settledEpochs(state)).isEqualTo(UInt64.valueOf(epoch + 1));
      if (epoch == 3) {
        final BeaconState restored = spec.deserializeBeaconState(state.sszSerialize());
        assertThat(restored.hashTreeRoot()).isEqualTo(state.hashTreeRoot());
        state = restored;
      }
    }
    assertThat(AggregateIssuance.issued(state)).isEqualTo(policy.allowance());
  }

  @Test
  void actualSyncAggregateQueuesBothParticipantAndProposerRewards() throws Exception {
    final BeaconState initial = spec.processSlots(realGenesis(), UInt64.ONE);
    final MutableBeaconStateCapella state =
        initial.toVersionCapella().orElseThrow().createWritableCopy();
    final int committeeSize =
        SpecConfigAltair.required(spec.getGenesisSpecConfig()).getSyncCommitteeSize();
    final var aggregate =
        SyncAggregateSchema.create(committeeSize)
            .create(IntStream.range(0, committeeSize).boxed().toList(), BLSSignature.infinity());
    spec.getGenesisSpec()
        .getBlockProcessor()
        .processSyncAggregate(state, aggregate, BLSSignatureVerifier.NOOP);
    assertThat(state.getBalances()).containsExactlyElementsOf(initial.getBalances());
    assertThat(AggregateIssuance.weights(state).stream().anyMatch(weight -> !weight.get().isZero()))
        .isTrue();
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.ZERO);
  }

  @Test
  void actualSlashingAppliesPenaltyAndQueuesWhistleblowerReward() throws Exception {
    final BeaconState initial = spec.processSlots(realGenesis(), UInt64.ONE);
    final MutableBeaconStateCapella state =
        initial.toVersionCapella().orElseThrow().createWritableCopy();
    mutators.slashValidator(state, 0, mutators.createValidatorExitContextSupplier(state));
    assertThat(state.getValidators().get(0).isSlashed()).isTrue();
    assertThat(state.getBalances().getElement(0).isLessThan(initial.getBalances().getElement(0)))
        .isTrue();
    assertThat(state.getBalances().getElement(1)).isEqualTo(initial.getBalances().getElement(1));
    assertThat(state.getBalances().getElement(2)).isEqualTo(initial.getBalances().getElement(2));
    assertThat(AggregateIssuance.weights(state).stream().anyMatch(weight -> !weight.get().isZero()))
        .isTrue();
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.ZERO);
  }

  @Test
  void actualAttestationEpochRewardsConsumeAggregateAllowance() throws Exception {
    BeaconState state = spec.processSlots(realGenesis(), UInt64.valueOf(8));
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.ZERO);
    state =
        state.updated(
            mutable -> {
              final var capella = MutableBeaconStateCapella.required(mutable);
              for (int i = 0; i < capella.getPreviousEpochParticipation().size(); i++) {
                capella.getPreviousEpochParticipation().set(i, SszByte.of((byte) 7));
              }
            });
    state = spec.processSlots(state, UInt64.valueOf(16));
    assertThat(AggregateIssuance.issued(state))
        .isEqualTo(policy.cumulativeAllowance(UInt64.valueOf(2)));
    assertThat(AggregateIssuance.weights(state).stream().allMatch(weight -> weight.get().isZero()))
        .isTrue();
  }

  @Test
  void disabledFutureForkSchemasCanBePreparedWithoutCapellaFieldCollisions() {
    final var definitions = spec.getGenesisSpec().getSchemaDefinitions();
    final var deneb =
        BeaconStateSchemaDeneb.create(spec.getGenesisSpecConfig(), definitions.getSchemaRegistry());
    assertThat(deneb.createEmpty().getSchema().getFieldsCount()).isEqualTo(28);
    assertThat(definitions.getBeaconStateSchema().createEmpty().getSchema().getFieldsCount())
        .isEqualTo(32);
  }

  @Test
  void refusesSettlementCounterInconsistentWithSlotAndWrongPolicyBeforeAnyEpoch() {
    final MutableBeaconStateCapella state = genesis();
    AggregateIssuance.settle(state, UInt64.ONE, policy);
    state.setSlot(UInt64.ONE);
    final BeaconState invalid = state.commitChanges();
    assertThatThrownBy(() -> spec.deserializeBeaconState(invalid.sszSerialize()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> spec.processSlots(invalid, UInt64.valueOf(2)))
        .hasMessageContaining("issuance settlement counter");
  }
}
