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

package tech.pegasys.teku.services.executionlayer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.ethereum.executionclient.AbstractExecutionEngineClient;
import tech.pegasys.teku.ethereum.executionclient.AbstractExecutionEngineClient.ExecutionGenesis;
import tech.pegasys.teku.ethereum.executionclient.schema.Response;
import tech.pegasys.teku.ethereum.executionlayer.ExecutionLayerManager;
import tech.pegasys.teku.infrastructure.async.SafeFuture;
import tech.pegasys.teku.infrastructure.events.EventChannels;
import tech.pegasys.teku.spec.Spec;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.networks.Eth2Network;

class ExecutionGenesisVerifierTest {
  private static final String HASH = "0x" + "12".repeat(32);
  private final Spec spec =
      TestSpecFactory.create(
          SpecMilestone.CAPELLA,
          Eth2Network.MINIMAL,
          builder ->
              builder
                  .depositChainId(20261016L)
                  .rawConfig(
                      Map.of(
                          "POS_ISSUANCE_ENABLED", true,
                          "POS_ISSUANCE_POST_GENESIS_ALLOWANCE_GWEI", "9999989356000000000",
                          "POS_ISSUANCE_GENESIS_EL_GWEI", "4500000000000",
                          "POS_ISSUANCE_GENESIS_CL_GWEI", "6144000000000",
                          "POS_ISSUANCE_GENESIS_EL_HASH", HASH,
                          "POS_ISSUANCE_STAGE_EPOCHS", 1800,
                          "POS_ISSUANCE_STAGE_WEIGHTS", "64,32,16,8,4,2,1")));
  private String chainId = "0x" + Long.toHexString(20261016);
  private ExecutionGenesis genesis = new ExecutionGenesis(HASH, "0x0", "0x0");
  private boolean rpcError;

  // Error Prone does not track the mock through Optional.of into the verifier.
  @SuppressWarnings("MockNotUsedInProduction")
  private SafeFuture<Void> verifyGenesis() {
    final AbstractExecutionEngineClient client = mock(AbstractExecutionEngineClient.class);
    when(client.getChainId())
        .thenReturn(SafeFuture.completedFuture(Response.fromPayloadReceivedAsJson(chainId)));
    when(client.getGenesis())
        .thenReturn(
            SafeFuture.completedFuture(
                rpcError
                    ? Response.fromErrorMessage("unavailable")
                    : Response.fromPayloadReceivedAsJson(genesis)));
    return ExecutionGenesisVerifier.verify(spec, Optional.of(client));
  }

  @Test
  void matchingExecutionGenesisAndChainAreAccepted() {
    assertThat(verifyGenesis().isCompletedNormally()).isTrue();
  }

  @Test
  void wrongChainIdIsRejectedEvenWhenGenesisHashMatches() {
    chainId = "0xeb8";
    assertThatThrownBy(() -> verifyGenesis().join())
        .hasRootCauseMessage("capped issuance execution chain ID mismatch");
  }

  @Test
  void wrongGenesisIsRejected() {
    genesis = new ExecutionGenesis("0x" + "ab".repeat(32), "0x0", "0x0");
    assertThatThrownBy(() -> verifyGenesis().join())
        .hasRootCauseMessage("capped issuance execution genesis hash mismatch");
  }

  @Test
  void powGenesisAndRpcErrorsAreRejected() {
    genesis = new ExecutionGenesis(HASH, "0x0", "0x1");
    assertThatThrownBy(() -> verifyGenesis().join())
        .hasRootCauseMessage("capped issuance requires a PoS execution genesis");
    rpcError = true;
    assertThatThrownBy(() -> verifyGenesis().join())
        .hasRootCauseMessage("unable to verify capped issuance execution genesis: unavailable");
  }

  @Test
  void stubEngineIsRejectedInCappedMode() {
    assertThatThrownBy(() -> ExecutionGenesisVerifier.verify(spec, Optional.empty()).join())
        .hasRootCauseMessage("capped issuance requires a real execution engine");
  }

  @Test
  void vanillaModeRequiresNoExtraExecutionRequests() {
    final AbstractExecutionEngineClient unused = mock(AbstractExecutionEngineClient.class);
    assertThat(
            ExecutionGenesisVerifier.verify(
                    TestSpecFactory.createMinimalCapella(), Optional.of(unused))
                .isCompletedNormally())
        .isTrue();
    verifyNoInteractions(unused);
  }

  @Test
  void failedVerificationPreventsServiceSubscriptions() {
    chainId = "0xeb8";
    final EventChannels channels = mock(EventChannels.class);
    final ExecutionLayerService service =
        new ExecutionLayerService(channels, mock(ExecutionLayerManager.class), this::verifyGenesis);
    assertThat(service.start().isCompletedExceptionally()).isTrue();
    verifyNoInteractions(channels);
  }
}
