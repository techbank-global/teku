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

package tech.pegasys.teku.ethereum.executionclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.hash.Hashing;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.ethereum.executionclient.schema.ExecutionPayloadV3;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadSchema;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsBellatrix;

class BluuEngineV3CarrierTest {
  private final ObjectMapper mapper =
      new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
  private final ExecutionPayloadSchema<?> legacy = schema(false);
  private final ObjectNode wire =
      mapper.valueToTree(ExecutionPayloadV3.fromInternalExecutionPayload(legacy.getDefault()));

  private static ExecutionPayloadSchema<?> schema(final boolean ha) {
    var spec =
        TestSpecFactory.create(
            SpecMilestone.DENEB,
            Eth2Network.MINIMAL,
            b -> {
              if (ha) {
                b.rawConfig(Map.of("BLUU_HA_VERSION", "1"));
              }
            });
    return SchemaDefinitionsBellatrix.required(spec.getGenesisSpec().getSchemaDefinitions())
        .getExecutionPayloadSchema();
  }

  private static final String EMPTY =
      "0x1dcc4de8dec75d7aab85b567b6ccd41ad312451b948a7413f0a142fd40d49347";
  // Independently calculated using ethers.keccak256(ethers.encodeRlp([PROOF])).
  private static final String PROOF =
      "0x" + "00".repeat(66) + "01" + "00".repeat(65) + "02" + "00".repeat(65);
  private static final String NON_EMPTY =
      "0xa266fbd89bac52308e3b58ac55e687cf1733793d897b6fb6729f0d08e48abb67";

  @Test
  void bootstrapRoundTripsExplicitEmptyBundleWithTransactions() throws Exception {
    var spec =
        TestSpecFactory.create(
            SpecMilestone.ELECTRA,
            Eth2Network.MINIMAL,
            b -> b.rawConfig(Map.of("BLUU_HA_VERSION", "2", "BLUU_HA_BOOTSTRAP", "true")));
    var active =
        SchemaDefinitionsBellatrix.required(spec.getGenesisSpec().getSchemaDefinitions())
            .getExecutionPayloadSchema();
    wire.put("bluuApprovalRoot", EMPTY);
    wire.putArray("bluuApprovalBundle");
    wire.putArray("transactions").add("0x01");
    assertRoundTrip(active);
    var decoded =
        mapper.treeToValue(wire, ExecutionPayloadV3.class).asInternalExecutionPayload(active);
    for (var config :
        List.of(
            Map.of("BLUU_HA_VERSION", "2"),
            Map.of("BLUU_HA_VERSION", "2", "BLUU_HA_BOOTSTRAP", "false"))) {
      var strict = TestSpecFactory.createMinimalElectra(b -> b.rawConfig(config));
      var schema =
          SchemaDefinitionsBellatrix.required(strict.getGenesisSpec().getSchemaDefinitions())
              .getExecutionPayloadSchema();
      assertThatThrownBy(() -> assertRoundTrip(schema))
          .hasMessageContaining("one proof per transaction");
      var replay = schema.sszDeserialize(decoded.sszSerialize());
      assertThatThrownBy(() -> ExecutionPayloadV3.fromInternalExecutionPayload(replay))
          .hasMessageContaining("one proof per transaction");
    }
  }

  @Test
  void legacyWireIsByteIdentical() throws Exception {
    var encoded =
        mapper.writeValueAsBytes(
            ExecutionPayloadV3.fromInternalExecutionPayload(legacy.getDefault()));
    assertThat(Hashing.sha256().hashBytes(encoded).toString())
        .isEqualTo("234091775fe4b9a2f9cd825d9c320b5c03d6cdd95f8335e1086224e323b6a26f");
  }

  @Test
  void emptyAndNonemptyBundlesSurviveEngineToSszAndBack() throws Exception {
    var active = schema(true);
    wire.put("bluuApprovalRoot", EMPTY);
    wire.putArray("bluuApprovalBundle");
    assertRoundTrip(active);
    wire.putArray("transactions").add("0x01");
    wire.putArray("bluuApprovalBundle").add(PROOF);
    wire.put("bluuApprovalRoot", NON_EMPTY);
    assertRoundTrip(active);
  }

  private void assertRoundTrip(final ExecutionPayloadSchema<?> active) throws Exception {
    var internal =
        mapper.treeToValue(wire, ExecutionPayloadV3.class).asInternalExecutionPayload(active);
    var replay = active.sszDeserialize(internal.sszSerialize());
    assertThat(
            mapper.<ObjectNode>valueToTree(ExecutionPayloadV3.fromInternalExecutionPayload(replay)))
        .isEqualTo(wire);
  }

  @Test
  void rejectsMissingOrUnexpectedCarrier() {
    var active = schema(true);
    assertThatThrownBy(
            () ->
                mapper
                    .treeToValue(wire, ExecutionPayloadV3.class)
                    .asInternalExecutionPayload(active))
        .hasMessageContaining("bluuApproval");
    wire.put("bluuApprovalRoot", EMPTY);
    wire.putArray("bluuApprovalBundle");
    assertThatThrownBy(
            () ->
                mapper
                    .treeToValue(wire, ExecutionPayloadV3.class)
                    .asInternalExecutionPayload(legacy))
        .hasMessageContaining("bluuApproval");
  }

  @Test
  void rejectsMalformedProofAndIncorrectCommitment() {
    wire.put("bluuApprovalRoot", EMPTY);
    wire.putArray("transactions").add("0x01");
    wire.putArray("bluuApprovalBundle");
    var fixed = schema(true);
    assertThatThrownBy(() -> assertRoundTrip(fixed)).hasMessageContaining("proof count");
    wire.putArray("bluuApprovalBundle").add("0x1234");
    assertThatThrownBy(() -> mapper.treeToValue(wire, ExecutionPayloadV3.class))
        .hasMessageContaining("198 bytes");
    wire.putArray("bluuApprovalBundle").add("0x" + "00".repeat(198));
    assertThatThrownBy(() -> mapper.treeToValue(wire, ExecutionPayloadV3.class))
        .hasMessageContaining("roster indices");
    wire.putArray("bluuApprovalBundle").add(PROOF);
    assertThatThrownBy(() -> mapper.treeToValue(wire, ExecutionPayloadV3.class))
        .hasMessageContaining("Keccak");
    wire.put("bluuApprovalRoot", NON_EMPTY.substring(2));
    assertThatThrownBy(() -> mapper.treeToValue(wire, ExecutionPayloadV3.class))
        .hasMessageContaining("32 bytes");
  }

  @Test
  void rejectsAnUnpairedRootRatherThanDroppingIt() {
    wire.put("bluuApprovalRoot", "0x" + "00".repeat(32));
    assertThatThrownBy(
            () ->
                mapper
                    .treeToValue(wire, ExecutionPayloadV3.class)
                    .asInternalExecutionPayload(legacy))
        .hasMessageContaining("bluuApproval");
  }
}
