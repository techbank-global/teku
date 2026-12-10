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

package tech.pegasys.teku.spec.logic.common.block;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.bls.BLS;
import tech.pegasys.teku.bls.BLSKeyPair;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.SpecVersion;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.datastructures.operations.Deposit;
import tech.pegasys.teku.spec.datastructures.operations.DepositData;
import tech.pegasys.teku.spec.datastructures.operations.DepositMessage;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.util.DataStructureUtil;

class BluuValidatorDepositTest {
  private static final UInt64 STAKE = UInt64.valueOf(1_000_000_000_000_000L);

  @Test
  void onlyAnExactSignedDepositCanCreateAValidatorAndNoTopUpIsCredited() {
    final var spec =
        TestSpecFactory.create(
            SpecMilestone.DENEB,
            Eth2Network.MINIMAL,
            builder ->
                builder
                    .rawConfig(Map.of("BLUU_VALIDATOR_STAKE_GWEI", STAKE.toString()))
                    .maxEffectiveBalance(STAKE)
                    .minDepositAmount(STAKE));
    final var genesis = spec.getGenesisSpec();
    final var processor = genesis.getBlockProcessor();
    final var empty = genesis.getSchemaDefinitions().getBeaconStateSchema().createEmpty();
    final var key = new DataStructureUtil(spec).randomKeyPair();
    final var wrongAmount = signedDeposit(genesis, key, UInt64.THIRTY_TWO_ETH);
    final var oneMillion = signedDeposit(genesis, key, STAKE);
    final var rejected =
        empty.updated(
            state ->
                processor.processDepositWithoutCheckingMerkleProof(
                    state, wrongAmount, Optional.empty(), false));
    assertThat(rejected.getValidators()).isEmpty();
    assertThat(rejected.getEth1DepositIndex()).isEqualTo(UInt64.ONE);

    final var accepted =
        rejected.updated(
            state ->
                processor.processDepositWithoutCheckingMerkleProof(
                    state, oneMillion, Optional.empty(), false));
    assertThat(accepted.getValidators()).hasSize(1);
    assertThat(accepted.getValidators().get(0).getEffectiveBalance()).isEqualTo(STAKE);
    assertThat(accepted.getBalances().get(0).get()).isEqualTo(STAKE);

    final var duplicate =
        accepted.updated(
            state ->
                processor.processDepositWithoutCheckingMerkleProof(
                    state, oneMillion, Optional.empty(), false));
    assertThat(duplicate.getValidators()).hasSize(1);
    assertThat(duplicate.getBalances().get(0).get()).isEqualTo(STAKE);
    assertThat(duplicate.getEth1DepositIndex()).isEqualTo(UInt64.valueOf(3));
  }

  private Deposit signedDeposit(final SpecVersion spec, final BLSKeyPair key, final UInt64 amount) {
    final var publicKey = key.getPublicKey();
    final var credentials = Bytes32.ZERO;
    final var root = spec.miscHelpers().computeDepositSigningRoot(publicKey, credentials, amount);
    final var message = new DepositMessage(publicKey, credentials, amount);
    return new Deposit(new DepositData(message, BLS.sign(key.getSecretKey(), root)));
  }
}
