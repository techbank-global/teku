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
import tech.pegasys.teku.spec.datastructures.state.beaconstate.versions.capella.MutableBeaconStateCapella;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsBellatrix;

/**
 * Real slot/epoch processing for the production schedule; simulated participation, not wall time.
 */
class AggregateIssuanceFullWindowTest {
  @Test
  void production192Validator12600EpochWindowSurvivesRestoreAndStopsExactly() throws Exception {
    final Map<String, Object> config = new HashMap<>(AggregateIssuancePolicyTest.config(1800));
    config.put(AggregateIssuancePolicy.GENESIS_CL_GWEI, "6144000000000");
    config.put(AggregateIssuancePolicy.ALLOWANCE_GWEI, "9999989356000000000");
    final Spec spec =
        TestSpecFactory.create(
            SpecMilestone.CAPELLA,
            Eth2Network.MINIMAL,
            builder -> builder.secondsPerSlot(12).slotDurationMs(12000).rawConfig(config));
    final AggregateIssuancePolicy policy =
        spec.getGenesisSpecConfig().getAggregateIssuancePolicy().orElseThrow();
    BeaconState state =
        new GenesisStateBuilder()
            .spec(spec)
            .addMockValidators(192)
            .executionPayloadHeader(
                SchemaDefinitionsBellatrix.required(spec.getGenesisSpec().getSchemaDefinitions())
                    .getExecutionPayloadHeaderSchema()
                    .getDefault())
            .build();
    state = spec.processSlots(state, UInt64.ONE);
    for (int epoch = 0; epoch < 12602; epoch++) {
      if (epoch > 0) {
        state =
            state.updated(
                mutable -> {
                  final var capella = MutableBeaconStateCapella.required(mutable);
                  for (int index = 0; index < capella.getValidators().size(); index++) {
                    capella.getPreviousEpochParticipation().set(index, SszByte.of((byte) 7));
                  }
                });
      }
      final MutableBeaconStateCapella withSync =
          state.toVersionCapella().orElseThrow().createWritableCopy();
      final int committeeSize =
          SpecConfigAltair.required(spec.getGenesisSpecConfig()).getSyncCommitteeSize();
      spec.getGenesisSpec()
          .getBlockProcessor()
          .processSyncAggregate(
              withSync,
              SyncAggregateSchema.create(committeeSize)
                  .create(
                      IntStream.range(0, committeeSize).boxed().toList(), BLSSignature.infinity()),
              BLSSignatureVerifier.NOOP);
      state = withSync.commitChanges();
      state = spec.processSlots(state, UInt64.valueOf((epoch + 1L) * 8));
      assertThat(AggregateIssuance.issued(state))
          .isEqualTo(policy.cumulativeAllowance(UInt64.valueOf(epoch + 1L)));
      assertThat(AggregateIssuance.settledEpochs(state)).isEqualTo(UInt64.valueOf(epoch + 1L));
      if (epoch == 6299) {
        final BeaconState restored = spec.deserializeBeaconState(state.sszSerialize());
        assertThat(restored.hashTreeRoot()).isEqualTo(state.hashTreeRoot());
        state = restored;
      }
    }
    assertThat(AggregateIssuance.issued(state)).isEqualTo(UInt64.valueOf("9999989356000000000"));
    assertThat(AggregateIssuance.weights(state).stream().allMatch(weight -> weight.get().isZero()))
        .isTrue();
  }
}
