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
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import tech.pegasys.teku.bls.BLSSignature;
import tech.pegasys.teku.bls.BLSSignatureVerifier;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszByte;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszBytes32;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszUInt64;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.Spec;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.config.SpecConfigAltair;
import tech.pegasys.teku.spec.config.SpecConfigElectra;
import tech.pegasys.teku.spec.datastructures.blocks.blockbody.versions.altair.SyncAggregateSchema;
import tech.pegasys.teku.spec.datastructures.interop.GenesisStateBuilder;
import tech.pegasys.teku.spec.datastructures.interop.MockStartValidatorKeyPairFactory;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.BeaconState;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.versions.electra.BeaconStateElectra;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.versions.electra.MutableBeaconStateElectra;
import tech.pegasys.teku.spec.datastructures.type.SszPublicKey;
import tech.pegasys.teku.spec.datastructures.type.SszSignature;
import tech.pegasys.teku.spec.datastructures.util.DepositGenerator;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsBellatrix;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsElectra;

class AggregateIssuanceDenebParityTest {
  private static final BigInteger ALLOWANCE = new BigInteger("9989998404000000000");

  private Map<String, Object> config(final boolean ha) {
    var values = new HashMap<>(AggregateIssuancePolicyTest.config(1800));
    values.put(AggregateIssuancePolicy.GENESIS_EL_GWEI, "10001500000000000");
    values.put(AggregateIssuancePolicy.GENESIS_CL_GWEI, "96000000000");
    values.put(AggregateIssuancePolicy.ALLOWANCE_GWEI, ALLOWANCE.toString());
    if (ha) {
      values.put("BLUU_HA_VERSION", "1");
    }
    return values;
  }

  private Spec spec(final SpecMilestone fork) {
    return TestSpecFactory.create(
        fork, Eth2Network.MINIMAL, b -> b.rawConfig(config(fork == SpecMilestone.DENEB)));
  }

  private Spec acceleratedElectraSpec() {
    var values = config(false);
    values.put(AggregateIssuancePolicy.STAGE_EPOCHS, 1);
    return TestSpecFactory.create(
        SpecMilestone.ELECTRA, Eth2Network.MINIMAL, b -> b.rawConfig(values));
  }

  private BeaconState exhausted(final Spec spec) throws Exception {
    BeaconState state = genesis(spec, 3);
    for (int epoch = 1; epoch <= 7; epoch++) {
      state = spec.processSlots(work(spec, state), UInt64.valueOf(8L * epoch));
    }
    assertThat(AggregateIssuance.issued(state).bigIntegerValue()).isEqualTo(ALLOWANCE);
    return state;
  }

  private BeaconState genesis(final Spec spec, final int validators) {
    return new GenesisStateBuilder()
        .spec(spec)
        .addMockValidators(validators)
        .executionPayloadHeader(
            SchemaDefinitionsBellatrix.required(spec.getGenesisSchemaDefinitions())
                .getExecutionPayloadHeaderSchema()
                .getDefault())
        .build();
  }

  private BeaconState work(final Spec spec, final BeaconState state) throws Exception {
    var copy = state.toVersionCapella().orElseThrow().createWritableCopy();
    for (int i = 0; i < 3; i++) {
      copy.getPreviousEpochParticipation().set(i, SszByte.of((byte) 7));
    }
    // Electra samples a different sync committee and proposer from the same seed.
    // Feed identical positive sync/proposer work into both real settlement paths.
    final var mutators = spec.getGenesisSpec().beaconStateMutators();
    mutators.increaseRewardBalance(copy, 0, UInt64.valueOf(21));
    mutators.increaseRewardBalance(copy, 1, UInt64.valueOf(42));
    mutators.increaseProposerBalance(copy, 2, UInt64.valueOf(9));
    return copy.commitChanges();
  }

  @Test
  void actualElectraSyncAggregateQueuesWorkWithoutDirectMinting() throws Exception {
    final Spec spec = spec(SpecMilestone.ELECTRA);
    final var initial = spec.processSlots(genesis(spec, 3), UInt64.ONE);
    final var state = BeaconStateElectra.required(initial).createWritableCopy();
    final int size = SpecConfigAltair.required(spec.getGenesisSpecConfig()).getSyncCommitteeSize();
    spec.getGenesisSpec()
        .getBlockProcessor()
        .processSyncAggregate(
            state,
            SyncAggregateSchema.create(size)
                .create(IntStream.range(0, size).boxed().toList(), BLSSignature.infinity()),
            BLSSignatureVerifier.NOOP);
    assertThat(state.getBalances()).containsExactlyElementsOf(initial.getBalances());
    assertThat(AggregateIssuance.weights(state).stream().anyMatch(w -> !w.get().isZero())).isTrue();
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.ZERO);
  }

  private void compare(final BeaconState oracle, final BeaconState candidate) {
    assertThat(candidate.getBalances()).containsExactlyElementsOf(oracle.getBalances());
    assertThat(AggregateIssuance.weights(candidate))
        .containsExactlyElementsOf(AggregateIssuance.weights(oracle));
    assertThat(AggregateIssuance.issued(candidate)).isEqualTo(AggregateIssuance.issued(oracle));
    assertThat(AggregateIssuance.settledEpochs(candidate))
        .isEqualTo(AggregateIssuance.settledEpochs(oracle));
  }

  private BigInteger balanceSum(final BeaconState state) {
    return state.getBalances().stream()
        .map(balance -> balance.get().bigIntegerValue())
        .reduce(BigInteger.ZERO, BigInteger::add);
  }

  @ParameterizedTest
  @EnumSource(
      value = SpecMilestone.class,
      names = {"DENEB", "ELECTRA"})
  void fullWindowMatchesPreviousForkAndIndependentBudget(final SpecMilestone fork)
      throws Exception {
    Spec old = spec(fork == SpecMilestone.DENEB ? SpecMilestone.CAPELLA : SpecMilestone.DENEB);
    Spec candidate = spec(fork);
    assertThat(candidate.getGenesisSpec().getMilestone()).isEqualTo(fork);
    BeaconState a = genesis(old, 3), b = genesis(candidate, 3);
    assertThat(b.getGenesisValidatorsRoot()).isEqualTo(a.getGenesisValidatorsRoot());
    compare(a, b);
    long weighted = 0;
    BigInteger last = BigInteger.ZERO;
    for (int epoch = 1; epoch <= 12602; epoch++) {
      if (epoch == 12601) {
        a =
            a.updated(
                s ->
                    old.getGenesisSpec()
                        .beaconStateMutators()
                        .decreaseBalance(s, 0, UInt64.valueOf(12345)));
        b =
            b.updated(
                s ->
                    candidate
                        .getGenesisSpec()
                        .beaconStateMutators()
                        .decreaseBalance(s, 0, UInt64.valueOf(12345)));
      }
      if (epoch > 1) {
        a = work(old, a);
        b = work(candidate, b);
        compare(a, b);
      }
      if (epoch == 6301) {
        assertThat(AggregateIssuance.weights(b).stream().anyMatch(w -> !w.get().isZero())).isTrue();
        var restored = candidate.deserializeBeaconState(b.sszSerialize());
        assertThat(restored.hashTreeRoot()).isEqualTo(b.hashTreeRoot());
        assertThat(restored.sszSerialize()).isEqualTo(b.sszSerialize());
        compare(b, restored);
        b = restored;
      }
      UInt64 end = UInt64.valueOf(epoch * 8L);
      a = old.processSlots(a, end);
      b = candidate.processSlots(b, end);
      compare(a, b);
      if (epoch <= 12600) {
        weighted += 64 >> ((epoch - 1) / 1800);
      }
      BigInteger issued =
          epoch == 1
              ? BigInteger.ZERO
              : ALLOWANCE.multiply(BigInteger.valueOf(weighted)).divide(BigInteger.valueOf(228600));
      assertThat(AggregateIssuance.issued(b).bigIntegerValue()).isEqualTo(issued);
      assertThat(AggregateIssuance.settledEpochs(b)).isEqualTo(UInt64.valueOf(epoch));
      if (epoch == 2) {
        assertThat(balanceSum(b)).isEqualTo(new BigInteger("96000000000").add(issued));
      }
      if (epoch == 12600) {
        assertThat(issued).isEqualTo(ALLOWANCE);
        last = balanceSum(b);
      }
      if (epoch > 12600) {
        assertThat(balanceSum(b)).isEqualTo(last.subtract(BigInteger.valueOf(12345)));
      }
    }

    // All validators now miss an epoch. Real epoch penalties still apply, and renewed
    // positive work cannot mint replacements for either those penalties or the direct debit.
    BigInteger beforePenalty = balanceSum(b);
    a = old.processSlots(a, UInt64.valueOf(12603 * 8L));
    b = candidate.processSlots(b, UInt64.valueOf(12603 * 8L));
    compare(a, b);
    BigInteger afterPenalty = balanceSum(b);
    assertThat(afterPenalty).isLessThan(beforePenalty);
    a = old.processSlots(work(old, a), UInt64.valueOf(12604 * 8L));
    b = candidate.processSlots(work(candidate, b), UInt64.valueOf(12604 * 8L));
    compare(a, b);
    assertThat(balanceSum(b)).isEqualTo(afterPenalty);
    assertThat(AggregateIssuance.issued(b).bigIntegerValue()).isEqualTo(ALLOWANCE);
  }

  @Test
  void cappedHaCannotScheduleForksOrReset() {
    var values = config(true);
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.CAPELLA,
                    Eth2Network.MINIMAL,
                    b -> b.denebForkEpoch(UInt64.ONE).rawConfig(values)))
        .hasMessageContaining("aggregate issuance requires");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.DENEB,
                    Eth2Network.MINIMAL,
                    b -> b.electraForkEpoch(UInt64.ONE).rawConfig(values)))
        .hasMessageContaining("BLUU_HA_VERSION=1 does not support Electra");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.DENEB,
                    Eth2Network.MINIMAL,
                    b -> b.hezeForkEpoch(UInt64.ONE).rawConfig(values)))
        .hasMessageContaining("BLUU_HA_VERSION=1 does not support Electra or later forks");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.DENEB,
                    Eth2Network.MINIMAL,
                    b -> b.ephemeryResetPeriod(UInt64.ONE).rawConfig(values)))
        .hasMessageContaining("aggregate issuance requires");
  }

  @Test
  void cappedElectraRejectsForkUpgradesResetsAndLegacyHa() {
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.DENEB,
                    Eth2Network.MINIMAL,
                    b -> b.electraForkEpoch(UInt64.ONE).rawConfig(config(false))))
        .hasMessageContaining("aggregate issuance requires");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.ELECTRA,
                    Eth2Network.MINIMAL,
                    b -> b.fuluForkEpoch(UInt64.ONE).rawConfig(config(false))))
        .hasMessageContaining("aggregate issuance requires");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.ELECTRA,
                    Eth2Network.MINIMAL,
                    b -> b.ephemeryResetPeriod(UInt64.ONE).rawConfig(config(false))))
        .hasMessageContaining("aggregate issuance requires");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.ELECTRA, Eth2Network.MINIMAL, b -> b.rawConfig(config(true))))
        .hasMessageContaining("BLUU_HA_VERSION=1 does not support Electra");
  }

  @Test
  void electraAppendsIssuanceFieldsOnlyWhenEnabled() {
    var standard = genesis(TestSpecFactory.create(SpecMilestone.ELECTRA, Eth2Network.MINIMAL), 3);
    var capped = genesis(spec(SpecMilestone.ELECTRA), 3);
    var standardFields = standard.getSchema().getFieldNames();
    var cappedFields = capped.getSchema().getFieldNames();
    assertThat(standardFields).hasSize(37).endsWith("pending_consolidations");
    assertThat(cappedFields).hasSize(41).startsWith(standardFields.toArray(String[]::new));
    assertThat(cappedFields)
        .endsWith(
            "issuance_config_commitment",
            "issuance_total",
            "issuance_pending_weights",
            "issuance_settled_epochs");

    var disabled = Map.<String, Object>of(AggregateIssuancePolicy.ENABLED, false);
    var explicitlyDisabled =
        TestSpecFactory.create(
            SpecMilestone.ELECTRA, Eth2Network.MINIMAL, b -> b.rawConfig(disabled));
    var disabledState = genesis(explicitlyDisabled, 3);
    assertThat(disabledState.sszSerialize()).isEqualTo(standard.sszSerialize());
    assertThat(disabledState.hashTreeRoot()).isEqualTo(standard.hashTreeRoot());
  }

  @Test
  void electraAppliesPendingDepositsAndConsolidationsAfterExhaustion() throws Exception {
    final Spec electra = acceleratedElectraSpec();
    final var schemas = SchemaDefinitionsElectra.required(electra.getGenesisSchemaDefinitions());
    final var state = exhausted(electra);
    final var stake = state.getValidators().get(0).getEffectiveBalance();
    final var newKey = new MockStartValidatorKeyPairFactory().generateKeyPairs(3, 4).getFirst();
    final var deposit =
        new DepositGenerator(electra, true).createDepositData(newKey, stake, newKey.getPublicKey());
    final var staged =
        state.updated(
            s -> {
              final var mutable = MutableBeaconStateElectra.required(s);
              mutable
                  .getPendingDeposits()
                  .append(
                      schemas
                          .getPendingDepositSchema()
                          .create(
                              new SszPublicKey(deposit.getPubkey()),
                              SszBytes32.of(deposit.getWithdrawalCredentials()),
                              SszUInt64.of(deposit.getAmount()),
                              new SszSignature(deposit.getSignature()),
                              SszUInt64.ZERO));
              // The queued transfer is ready to apply at the next epoch boundary.
              s.getValidators().update(0, v -> v.withWithdrawableEpoch(UInt64.valueOf(8)));
              mutable
                  .getPendingConsolidations()
                  .append(
                      schemas
                          .getPendingConsolidationSchema()
                          .create(SszUInt64.ZERO, SszUInt64.of(UInt64.ONE)));
            });
    final var next =
        BeaconStateElectra.required(
            electra.processSlots(work(electra, staged), UInt64.valueOf(64)));
    assertThat(next.getPendingDeposits()).isEmpty();
    assertThat(next.getPendingConsolidations()).isEmpty();
    assertThat(next.getValidators()).hasSize(4);
    assertThat(next.getValidators().get(3).getPublicKey()).isEqualTo(deposit.getPubkey());
    assertThat(next.getBalances().getElement(0))
        .isEqualTo(state.getBalances().getElement(0).minus(stake));
    assertThat(next.getBalances().getElement(1))
        .isEqualTo(state.getBalances().getElement(1).plus(stake));
    assertThat(next.getBalances().getElement(3)).isEqualTo(stake);
    assertThat(balanceSum(next)).isEqualTo(balanceSum(state).add(stake.bigIntegerValue()));
    assertThat(AggregateIssuance.issued(next)).isEqualTo(AggregateIssuance.issued(state));
    assertThat(AggregateIssuance.settledEpochs(next)).isEqualTo(UInt64.valueOf(8));
    assertThat(AggregateIssuance.weights(next))
        .containsExactlyElementsOf(AggregateIssuance.weights(state));
  }

  @Test
  void electraSlashingPenaltyAppliesButWhistleblowerRewardsDoNotMintAfterCap() throws Exception {
    final Spec electra = acceleratedElectraSpec();
    final var state = exhausted(electra);
    final var mutators = electra.getGenesisSpec().beaconStateMutators();
    final var slashed =
        state.updated(
            s -> mutators.slashValidator(s, 0, mutators.createValidatorExitContextSupplier(s)));
    final int quotient =
        SpecConfigElectra.required(electra.getGenesisSpecConfig())
            .getMinSlashingPenaltyQuotientElectra();
    final var penalty = state.getValidators().get(0).getEffectiveBalance().dividedBy(quotient);
    assertThat(slashed.getValidators().get(0).isSlashed()).isTrue();
    assertThat(balanceSum(slashed))
        .isEqualTo(balanceSum(state).subtract(penalty.bigIntegerValue()));
    assertThat(AggregateIssuance.issued(slashed)).isEqualTo(AggregateIssuance.issued(state));
    assertThat(AggregateIssuance.weights(slashed))
        .containsExactlyElementsOf(AggregateIssuance.weights(state));
  }

  @ParameterizedTest
  @EnumSource(
      value = SpecMilestone.class,
      names = {"DENEB", "ELECTRA"})
  void rejectsWrongGenesisAndCommitment(final SpecMilestone fork) {
    Spec candidate = spec(fork);
    assertThatThrownBy(() -> genesis(candidate, 2))
        .hasMessageContaining("consensus genesis supply mismatch");
    BeaconState valid = genesis(candidate, 3);
    var changed = config(fork == SpecMilestone.DENEB);
    changed.put(
        AggregateIssuancePolicy.GENESIS_EL_HASH,
        Bytes32.fromHexString("0x" + "01".repeat(32)).toHexString());
    Spec wrongExecution =
        TestSpecFactory.create(fork, Eth2Network.MINIMAL, b -> b.rawConfig(changed));
    assertThatThrownBy(() -> genesis(wrongExecution, 3))
        .hasMessageContaining("execution genesis hash mismatch");

    changed.put(AggregateIssuancePolicy.GENESIS_EL_HASH, Bytes32.ZERO.toHexString());
    changed.put(AggregateIssuancePolicy.STAGE_EPOCHS, 900);
    Spec different = TestSpecFactory.create(fork, Eth2Network.MINIMAL, b -> b.rawConfig(changed));
    assertThatThrownBy(() -> different.deserializeBeaconState(valid.sszSerialize()))
        .hasMessageContaining("commitment mismatch");
  }
}
