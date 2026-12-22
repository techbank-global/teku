/*
 * Copyright (c) 2026 Consensys Incorporated. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package tech.pegasys.teku.ethereum.executionclient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static tech.pegasys.teku.infrastructure.logging.EventLogger.EVENT_LOG;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.hash.Hashing;
import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.apache.logging.log4j.LogManager;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.ethereum.events.ExecutionClientEventsChannel;
import tech.pegasys.teku.ethereum.executionclient.methods.EngineGetPayloadV4;
import tech.pegasys.teku.ethereum.executionclient.methods.EngineNewPayloadV4;
import tech.pegasys.teku.ethereum.executionclient.methods.JsonRpcRequestParams;
import tech.pegasys.teku.ethereum.executionclient.schema.ExecutionPayloadV3;
import tech.pegasys.teku.infrastructure.time.StubTimeProvider;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.Spec;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.datastructures.blocks.blockbody.versions.electra.BeaconBlockBodySchemaElectra;
import tech.pegasys.teku.spec.datastructures.execution.ExecutionPayload;
import tech.pegasys.teku.spec.datastructures.execution.GetPayloadResponse;
import tech.pegasys.teku.spec.datastructures.execution.NewPayloadRequest;
import tech.pegasys.teku.spec.datastructures.execution.versions.deneb.ExecutionPayloadDeneb;
import tech.pegasys.teku.spec.executionlayer.PayloadStatus;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsBellatrix;
import tech.pegasys.teku.spec.util.DataStructureUtil;

class BluuEngineV4CarrierTest {
  private static final UInt64 SLOT = UInt64.ONE;
  private static final String EMPTY_ROOT =
      "0x1dcc4de8dec75d7aab85b567b6ccd41ad312451b948a7413f0a142fd40d49347";
  private static final String CERTIFICATE =
      "0x0001"
          + "11".repeat(64)
          + "00"
          + "0011"
          + "22".repeat(64)
          + "00"
          + "0100"
          + "33".repeat(64)
          + "00";
  // Independent OpenSSL Keccak-256 over RLP([certificate]); SSZ vectors use Python hashlib.
  private static final String CERTIFICATE_ROOT =
      "0xb9c93dcc252685e46c3f8e1121208d8238eee79dd2b4be212d06dfa717e1df66";
  private static final String LIVENESS_RECORD = "0x010100" + "33".repeat(64) + "00";
  private static final String LIVENESS_ROOT =
      "0xdf2f3679518d6d8e648389744eeb36acce738ec1f13964ca775d7455518965b0";
  private static final String BUNDLE_SSZ_ROOT =
      "0x9853a1fa1b84e42779d5d6176f8624766fe810bf0ac9207d96888f073cb31e69";
  private static final String PAYLOAD_SSZ_ROOT =
      "0x859258a11aff8269c6c9878f9d99a250b6bf7ad9e86a42f725ea3d7e3788c89c";
  // EIP-7685 consolidation request: type, source address, source pubkey, target pubkey.
  private static final String EXECUTION_REQUEST =
      "0x02" + "ab".repeat(20) + "cd".repeat(48) + "ef".repeat(48);

  private final MockWebServer server = new MockWebServer();
  private final ObjectMapper mapper = new ObjectMapper();
  private final Spec legacySpec = TestSpecFactory.createMinimalElectra();
  private ExecutionEngineClient client;

  @BeforeEach
  void setUp() throws IOException {
    server.start(InetAddress.getLoopbackAddress(), 0);
    final var clock = StubTimeProvider.withTimeInSeconds(0);
    client =
        new OkHttpHttpExecutionEngineClient(
            OkHttpClientCreator.create(
                Duration.ofSeconds(5), LogManager.getLogger(), Optional.empty(), clock),
            server.url("/").toString(),
            EVENT_LOG,
            clock,
            mock(ExecutionClientEventsChannel.class));
  }

  @AfterEach
  void tearDown() throws IOException {
    server.shutdown();
  }

  @Test
  void electraGenesisCarriesNonemptyCertificateAndExecutionRequestsAcrossEngineV4AndSsz()
      throws Exception {
    final Spec spec = haElectraSpec();
    assertThat(spec.getGenesisSpec().getMilestone()).isEqualTo(SpecMilestone.ELECTRA);
    final var defs = definitions(spec);
    final var context = new DataStructureUtil(spec).randomPayloadExecutionContext(false);
    final var wire = certificatePayload();
    enqueueGetPayload(wire);
    final GetPayloadResponse result =
        new EngineGetPayloadV4(client, spec)
            .execute(new JsonRpcRequestParams.Builder().add(context).add(SLOT).build())
            .get(5, TimeUnit.SECONDS);
    final JsonNode getPayloadRpc = takeRequest("engine_getPayloadV4");
    assertThat(getPayloadRpc.path("params")).hasSize(1);
    assertThat(getPayloadRpc.path("params").get(0).asText())
        .isEqualTo(context.getPayloadId().toHexString());

    final var payloadSchema = defs.getExecutionPayloadSchema();
    final var payload = payloadSchema.sszDeserialize(result.getExecutionPayload().sszSerialize());
    assertThat(ExecutionPayloadDeneb.required(payload).getBluuApprovalBundle())
        .contains(List.of(Bytes.fromHexString(CERTIFICATE)));
    assertThat(ExecutionPayloadDeneb.required(payload).getBluuApprovalRoot())
        .contains(Bytes32.fromHexString(CERTIFICATE_ROOT));
    assertThat(payload.hashTreeRoot().toHexString()).isEqualTo(PAYLOAD_SSZ_ROOT);
    assertThat(Hashing.sha256().hashBytes(payload.sszSerialize().toArray()).toString())
        .isEqualTo("b4eee9e58d849513cd132f4df5748afa73c0a5cbb5928d451034dbf862025720");

    final var headerSchema = defs.getExecutionPayloadHeaderSchema();
    final var header = headerSchema.createFromExecutionPayload(payload);
    assertThat(headerSchema.sszDeserialize(header.sszSerialize())).isEqualTo(header);
    assertThat(header.hashTreeRoot()).isEqualTo(payload.hashTreeRoot());
    assertThat(Hashing.sha256().hashBytes(header.sszSerialize().toArray()).toString())
        .isEqualTo("7889da41b82fb82dd8e3b2cf90636a81ab2dfc84770bf82cef5fbcdaa37b74c2");
    assertThat(header.toVersionDeneb().orElseThrow().getBluuApprovalBundleSszRoot())
        .contains(Bytes32.fromHexString(BUNDLE_SSZ_ROOT));

    final var executionRequests = result.getExecutionRequests().orElseThrow();
    assertThat(executionRequests.getConsolidations()).hasSize(1);
    final BeaconBlockBodySchemaElectra<?> bodySchema =
        defs.getBeaconBlockBodySchema().toVersionElectra().orElseThrow();
    final var bodyTree =
        bodySchema
            .createEmpty()
            .getBackingNode()
            .updated(
                bodySchema.getChildGeneralizedIndex(bodySchema.getFieldIndex("execution_payload")),
                payload.getBackingNode())
            .updated(
                bodySchema.getChildGeneralizedIndex(bodySchema.getFieldIndex("execution_requests")),
                executionRequests.getBackingNode());
    final var blocks = new DataStructureUtil(spec);
    final var full =
        blocks.signedBlock(
            blocks.randomBeaconBlock(SLOT, bodySchema.createFromBackingNode(bodyTree)));
    final var reloadedFull = defs.getSignedBeaconBlockSchema().sszDeserialize(full.sszSerialize());
    final var blinded = reloadedFull.blind(defs);
    final var reloadedBlinded =
        defs.getSignedBlindedBeaconBlockSchema().sszDeserialize(blinded.sszSerialize());
    assertThat(reloadedBlinded.hashTreeRoot()).isEqualTo(reloadedFull.hashTreeRoot());
    assertThat(reloadedBlinded.getMessage().getBody().getOptionalExecutionPayloadHeader())
        .contains(header);
    assertThat(reloadedBlinded.getMessage().getBody().getOptionalExecutionRequests())
        .contains(executionRequests);
    assertThatThrownBy(() -> reloadedBlinded.unblind(defs, tamperWithCertificate(payload)))
        .hasMessageContaining("does not match provided replacement root");
    final var unblinded = reloadedBlinded.unblind(defs, payload);
    assertThat(unblinded).isEqualTo(reloadedFull);
    final var request =
        spec.getBlockProcessor(SLOT)
            .computeNewPayloadRequest(
                defs.getBeaconStateSchema().createEmpty(), unblinded.getMessage().getBody());
    assertThat(request.getExecutionRequests())
        .contains(List.of(Bytes.fromHexString(EXECUTION_REQUEST)));

    final JsonNode params = submitAndCapture(request);
    assertThat(params).hasSize(4);
    assertThat(params.get(0)).isEqualTo(wire);
    assertThat(params.get(1)).isEqualTo(mapper.createArrayNode());
    assertThat(params.get(2).asText()).isEqualTo(Bytes32.ZERO.toHexString());
    assertThat(params.get(3)).isEqualTo(mapper.createArrayNode().add(EXECUTION_REQUEST));
    assertInvalidWithoutRpc(tamperWithCertificate(request.getExecutionPayload()));
  }

  @Test
  void engineV4KeepsEmptyCarrierDistinctFromAbsentCarrier() throws Exception {
    final Spec haSpec = haElectraSpec();
    final ObjectNode absent = legacyPayload();
    final ObjectNode empty = absent.deepCopy();
    empty.put("bluuApprovalRoot", EMPTY_ROOT).putArray("bluuApprovalBundle");
    final var acceptedAbsent = getPayload(legacySpec, absent).getExecutionPayload();
    final var acceptedEmpty = getPayload(haSpec, empty).getExecutionPayload();
    assertThat(ExecutionPayloadDeneb.required(acceptedAbsent).getBluuApprovalBundle()).isEmpty();
    assertThat(ExecutionPayloadDeneb.required(acceptedEmpty).getBluuApprovalBundle())
        .contains(List.of());
    assertThat(submitAndCapture(request(acceptedAbsent)).get(0)).isEqualTo(absent);
    assertThat(submitAndCapture(request(acceptedEmpty)).get(0)).isEqualTo(empty);

    assertThatThrownBy(() -> getPayload(haSpec, absent))
        .hasRootCauseMessage("bluuApprovalBundle presence does not match chain configuration");
    takeRequest("engine_getPayloadV4");
    assertThatThrownBy(() -> getPayload(legacySpec, empty))
        .hasRootCauseMessage("bluuApprovalBundle presence does not match chain configuration");
    takeRequest("engine_getPayloadV4");
  }

  @Test
  void bootstrapUsesTheSameElectraCarrierBeforeAndAfterActivation() throws Exception {
    final Spec spec =
        TestSpecFactory.create(
            SpecMilestone.ELECTRA,
            Eth2Network.MINIMAL,
            __ -> {},
            Map.of("BLUU_HA_VERSION", "2", "BLUU_HA_BOOTSTRAP", "true", "ELECTRA_FORK_EPOCH", "0"));
    final ObjectNode empty = certificatePayload();
    empty.put("bluuApprovalRoot", EMPTY_ROOT).putArray("bluuApprovalBundle");
    final ObjectNode live = legacyPayload();
    live.put("bluuApprovalRoot", LIVENESS_ROOT).putArray("bluuApprovalBundle").add(LIVENESS_RECORD);
    for (final var wire : List.of(empty, live, certificatePayload())) {
      final var imported = getPayload(spec, wire).getExecutionPayload();
      final var payload =
          definitions(spec).getExecutionPayloadSchema().sszDeserialize(imported.sszSerialize());
      assertThat(submitAndCapture(request(payload)).get(0)).isEqualTo(wire);
    }
  }

  @Test
  void electraV4CarriesLivenessWithoutTransactions() throws Exception {
    final Spec spec = haElectraSpec();
    final ObjectNode wire = legacyPayload();
    wire.put("bluuApprovalRoot", LIVENESS_ROOT).putArray("bluuApprovalBundle").add(LIVENESS_RECORD);
    final var imported = getPayload(spec, wire).getExecutionPayload();
    final var payload =
        definitions(spec).getExecutionPayloadSchema().sszDeserialize(imported.sszSerialize());
    assertThat(payload.getTransactions()).isEmpty();
    assertThat(submitAndCapture(request(payload)).get(0)).isEqualTo(wire);
  }

  @Test
  void engineNewPayloadV4RejectsChangedCertificateFromSszBeforeSendingRpc() throws Exception {
    // Use the already supported Deneb v2 schema to isolate V4's local validation from the fork
    // gate.
    final var deneb =
        TestSpecFactory.createMinimalDeneb(b -> b.rawConfig(Map.of("BLUU_HA_VERSION", "2")));
    final var payload =
        mapper
            .treeToValue(certificatePayload(), ExecutionPayloadV3.class)
            .asInternalExecutionPayload(definitions(deneb).getExecutionPayloadSchema());
    assertInvalidWithoutRpc(tamperWithCertificate(payload));
  }

  private void assertInvalidWithoutRpc(final ExecutionPayload payload) throws Exception {
    final int calls = server.getRequestCount();
    final var result = submit(request(payload));
    assertThat(result.hasInvalidStatus()).isTrue();
    assertThat(result.getValidationError())
        .contains("bluuApprovalRoot differs from Keccak256(RLP(bundle))");
    assertThat(server.getRequestCount()).isEqualTo(calls);
  }

  private static Spec haElectraSpec() {
    return TestSpecFactory.create(
        SpecMilestone.ELECTRA,
        Eth2Network.MINIMAL,
        __ -> {},
        Map.of("BLUU_HA_VERSION", "2", "ELECTRA_FORK_EPOCH", "0"));
  }

  private static SchemaDefinitionsBellatrix definitions(final Spec spec) {
    return SchemaDefinitionsBellatrix.required(spec.atSlot(SLOT).getSchemaDefinitions());
  }

  private ObjectNode legacyPayload() {
    return mapper.valueToTree(
        ExecutionPayloadV3.fromInternalExecutionPayload(
            definitions(legacySpec).getExecutionPayloadSchema().getDefault()));
  }

  private ObjectNode certificatePayload() {
    final ObjectNode payload = legacyPayload();
    payload.put("blockNumber", "0x1");
    payload.putArray("transactions").add("0x01");
    payload
        .put("bluuApprovalRoot", CERTIFICATE_ROOT)
        .putArray("bluuApprovalBundle")
        .add(CERTIFICATE);
    return payload;
  }

  private ExecutionPayload tamperWithCertificate(final ExecutionPayload payload) {
    final byte[] encoded = payload.sszSerialize().toArray();
    encoded[encoded.length - 2] ^= 1;
    return (ExecutionPayload) payload.getSchema().sszDeserialize(Bytes.wrap(encoded));
  }

  private GetPayloadResponse getPayload(final Spec spec, final ObjectNode wire) throws Exception {
    enqueueGetPayload(wire);
    final var context = new DataStructureUtil(spec).randomPayloadExecutionContext(false);
    final var result =
        new EngineGetPayloadV4(client, spec)
            .execute(new JsonRpcRequestParams.Builder().add(context).add(SLOT).build())
            .get(5, TimeUnit.SECONDS);
    takeRequest("engine_getPayloadV4");
    return result;
  }

  private void enqueueGetPayload(final ObjectNode payload) {
    final ObjectNode result = mapper.createObjectNode();
    result.set("executionPayload", payload);
    result.put("blockValue", "0x0");
    final ObjectNode blobsBundle = result.putObject("blobsBundle");
    blobsBundle.putArray("commitments");
    blobsBundle.putArray("proofs");
    blobsBundle.putArray("blobs");
    result.putArray("executionRequests").add(EXECUTION_REQUEST);
    enqueue(result);
  }

  private static NewPayloadRequest request(final ExecutionPayload payload) {
    return new NewPayloadRequest(
        payload, List.of(), Bytes32.ZERO, List.of(Bytes.fromHexString(EXECUTION_REQUEST)));
  }

  private JsonNode submitAndCapture(final NewPayloadRequest request) throws Exception {
    enqueue(mapper.createObjectNode().put("status", "VALID"));
    assertThat(submit(request).hasValidStatus()).isTrue();
    return takeRequest("engine_newPayloadV4").path("params");
  }

  private PayloadStatus submit(final NewPayloadRequest request) throws Exception {
    return new EngineNewPayloadV4(client)
        .execute(
            new JsonRpcRequestParams.Builder()
                .add(request.getExecutionPayload())
                .add(request.getVersionedHashes().orElseThrow())
                .add(request.getParentBeaconBlockRoot().orElseThrow())
                .add(request.getExecutionRequests().orElseThrow())
                .build())
        .get(5, TimeUnit.SECONDS);
  }

  private void enqueue(final JsonNode result) {
    final ObjectNode response = mapper.createObjectNode().put("jsonrpc", "2.0").put("id", 0);
    response.set("result", result);
    server.enqueue(
        new MockResponse()
            .addHeader("Content-Type", "application/json")
            .setBody(response.toString()));
  }

  private JsonNode takeRequest(final String method) throws Exception {
    final var request = server.takeRequest(5, TimeUnit.SECONDS);
    assertThat(request).isNotNull();
    final var rpc = mapper.readTree(request.getBody().readUtf8());
    assertThat(rpc.path("method").asText()).isEqualTo(method);
    return rpc;
  }
}
