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

import static com.google.common.base.Preconditions.checkState;

import java.math.BigInteger;
import java.util.Optional;
import tech.pegasys.teku.ethereum.executionclient.AbstractExecutionEngineClient;
import tech.pegasys.teku.ethereum.executionclient.schema.Response;
import tech.pegasys.teku.infrastructure.async.SafeFuture;
import tech.pegasys.teku.spec.Spec;

/** Refuse capped-chain startup against a different execution network or monetary genesis. */
final class ExecutionGenesisVerifier {
  private ExecutionGenesisVerifier() {}

  static SafeFuture<Void> verify(
      final Spec spec, final Optional<AbstractExecutionEngineClient> engineClient) {
    final var config = spec.getGenesisSpecConfig();
    final var policy = config.getAggregateIssuancePolicy();
    if (policy.isEmpty()) {
      return SafeFuture.COMPLETE;
    }
    if (engineClient.isEmpty()) {
      return SafeFuture.failedFuture(
          new IllegalStateException("capped issuance requires a real execution engine"));
    }
    final var client = engineClient.orElseThrow();
    return client
        .getChainId()
        .thenApply(ExecutionGenesisVerifier::requirePayload)
        .thenCompose(
            chainId -> {
              checkState(
                  decodeQuantity(chainId).equals(BigInteger.valueOf(config.getDepositChainId())),
                  "capped issuance execution chain ID mismatch");
              return client.getGenesis();
            })
        .thenApply(ExecutionGenesisVerifier::requirePayload)
        .thenAccept(
            genesis -> {
              checkState(
                  decodeQuantity(genesis.number()).signum() == 0
                      && decodeQuantity(genesis.difficulty()).signum() == 0,
                  "capped issuance requires a PoS execution genesis");
              checkState(
                  policy.get().genesisElHash().toHexString().equalsIgnoreCase(genesis.hash()),
                  "capped issuance execution genesis hash mismatch");
            });
  }

  private static BigInteger decodeQuantity(final String value) {
    checkState(
        value != null && value.matches("0x[0-9a-fA-F]+"),
        "invalid execution RPC quantity: %s",
        value);
    return new BigInteger(value.substring(2), 16);
  }

  private static <T> T requirePayload(final Response<T> response) {
    checkState(
        response.isSuccess() && response.payload() != null,
        "unable to verify capped issuance execution genesis: %s",
        response.errorMessage());
    return response.payload();
  }
}
