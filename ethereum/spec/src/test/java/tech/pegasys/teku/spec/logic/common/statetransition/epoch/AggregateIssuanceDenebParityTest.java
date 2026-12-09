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
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsBellatrix;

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
    int size = SpecConfigAltair.required(spec.getGenesisSpecConfig()).getSyncCommitteeSize();
    spec.getGenesisSpec()
        .getBlockProcessor()
        .processSyncAggregate(
            copy,
            SyncAggregateSchema.create(size)
                .create(IntStream.range(0, size).boxed().toList(), BLSSignature.infinity()),
            BLSSignatureVerifier.NOOP);
    return copy.commitChanges();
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

  @Test
  void fullWindowWithCommittedGenesisMatchesCapellaAndIndependentBudget() throws Exception {
    Spec old = spec(SpecMilestone.CAPELLA);
    Spec ha = spec(SpecMilestone.DENEB);
    BeaconState a = genesis(old, 3), b = genesis(ha, 3);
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
                    ha.getGenesisSpec()
                        .beaconStateMutators()
                        .decreaseBalance(s, 0, UInt64.valueOf(12345)));
      }
      if (epoch > 1) {
        a = work(old, a);
        b = work(ha, b);
        compare(a, b);
      }
      if (epoch == 6301) {
        assertThat(AggregateIssuance.weights(b).stream().anyMatch(w -> !w.get().isZero())).isTrue();
        var restored = ha.deserializeBeaconState(b.sszSerialize());
        assertThat(restored.hashTreeRoot()).isEqualTo(b.hashTreeRoot());
        b = restored;
      }
      UInt64 end = UInt64.valueOf(epoch * 8L);
      a = old.processSlots(a, end);
      b = ha.processSlots(b, end);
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
        .hasMessageContaining("aggregate issuance requires");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.DENEB,
                    Eth2Network.MINIMAL,
                    b -> b.hezeForkEpoch(UInt64.ONE).rawConfig(values)))
        .hasMessageContaining("aggregate issuance requires");
    assertThatThrownBy(
            () ->
                TestSpecFactory.create(
                    SpecMilestone.DENEB,
                    Eth2Network.MINIMAL,
                    b -> b.ephemeryResetPeriod(UInt64.ONE).rawConfig(values)))
        .hasMessageContaining("aggregate issuance requires");
  }

  @Test
  void denebRejectsWrongGenesisAndCommitment() {
    Spec ha = spec(SpecMilestone.DENEB);
    assertThatThrownBy(() -> genesis(ha, 2))
        .hasMessageContaining("consensus genesis supply mismatch");
    BeaconState valid = genesis(ha, 3);
    var changed = config(true);
    changed.put(AggregateIssuancePolicy.STAGE_EPOCHS, 900);
    Spec different =
        TestSpecFactory.create(SpecMilestone.DENEB, Eth2Network.MINIMAL, b -> b.rawConfig(changed));
    assertThatThrownBy(() -> different.deserializeBeaconState(valid.sszSerialize()))
        .hasMessageContaining("commitment mismatch");
  }
}
