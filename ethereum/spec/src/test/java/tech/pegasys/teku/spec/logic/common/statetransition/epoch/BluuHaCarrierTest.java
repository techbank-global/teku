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

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsBellatrix;

class BluuHaCarrierTest {
  @Test
  void ordinaryDenebRetainsItsSeventeenFieldRoot() {
    var spec = TestSpecFactory.create(SpecMilestone.DENEB, Eth2Network.MINIMAL, b -> {});
    var defs = SchemaDefinitionsBellatrix.required(spec.getGenesisSpec().getSchemaDefinitions());
    var payload = defs.getExecutionPayloadSchema().getDefault();
    var header = defs.getExecutionPayloadHeaderSchema().createFromExecutionPayload(payload);
    assertThat(payload.getSchema().getFieldNames()).hasSize(17);
    assertThat(header.getSchema().getFieldNames()).hasSize(17);
    // Independent SHA-256 merkleization of the minimal-preset Deneb zero payload.
    assertThat(payload.hashTreeRoot().toHexString())
        .isEqualTo("0x6cb5cb31dafe3baa9e19f4d993edc7c3d6681ba8cf8f9f3c510d0490fc107a80");
    assertThat(header.hashTreeRoot()).isEqualTo(payload.hashTreeRoot());
  }

  @ParameterizedTest
  @ValueSource(strings = {"1", "2"})
  void optInAddsAnSszCommittedCarrierAndBlindedRoot(final String version) {
    var spec =
        TestSpecFactory.create(
            SpecMilestone.DENEB,
            Eth2Network.MINIMAL,
            b -> b.rawConfig(Map.of("BLUU_HA_VERSION", version)));
    var defs = SchemaDefinitionsBellatrix.required(spec.getGenesisSpec().getSchemaDefinitions());
    var payload = defs.getExecutionPayloadSchema().getDefault();
    var header = defs.getExecutionPayloadHeaderSchema().createFromExecutionPayload(payload);
    assertThat(payload.getSchema().getFieldNames()).endsWith("bluu_approval_bundle");
    assertThat(header.getSchema().getFieldNames())
        .endsWith("bluu_approval_root", "bluu_approval_bundle_root");
    assertThat(header.hashTreeRoot()).isEqualTo(payload.hashTreeRoot());
  }

  @Test
  void electraGenesisDoesNotAcceptTheDenebV1Carrier() {
    assertThatThrownBy(
            () ->
                TestSpecFactory.createMinimalElectra(
                    b -> b.rawConfig(Map.of("BLUU_HA_VERSION", "1"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("BLUU_HA_VERSION=1");
  }

  @Test
  void bootstrapRequiresElectraV2AtGenesis() {
    assertThatThrownBy(
            () ->
                TestSpecFactory.createMinimalElectra(
                    b -> b.rawConfig(Map.of("BLUU_HA_BOOTSTRAP", true))))
        .hasMessageContaining("BLUU_HA_BOOTSTRAP");
    var config = Map.of("BLUU_HA_VERSION", "2", "BLUU_HA_BOOTSTRAP", "true");
    assertThatThrownBy(() -> TestSpecFactory.createMinimalDeneb(b -> b.rawConfig(config)))
        .hasMessageContaining("BLUU_HA_BOOTSTRAP");
    var malformed = Map.of("BLUU_HA_VERSION", "2", "BLUU_HA_BOOTSTRAP", "yes");
    assertThatThrownBy(() -> TestSpecFactory.createMinimalElectra(b -> b.rawConfig(malformed)))
        .hasMessageContaining("BLUU_HA_BOOTSTRAP");
  }

  @Test
  void v2RejectsAnInPlaceElectraFork() {
    assertThatThrownBy(
            () ->
                TestSpecFactory.createMinimalElectra(
                    b -> b.rawConfig(Map.of("BLUU_HA_VERSION", "2")).electraForkEpoch(UInt64.ONE)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("BLUU_HA_VERSION=2");
  }

  @Test
  void v2RejectsLaterForksEvenWhenElectraStartsAtGenesis() {
    assertThatThrownBy(
            () ->
                TestSpecFactory.createMinimalElectra(
                    b -> b.rawConfig(Map.of("BLUU_HA_VERSION", "2")).fuluForkEpoch(UInt64.ONE)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("BLUU_HA_VERSION=2");
  }
}
