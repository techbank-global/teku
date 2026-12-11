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

package tech.pegasys.teku.spec.logic.versions.electra.statetransition.epoch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.jupiter.api.Test;
import tech.pegasys.teku.bls.BLS;
import tech.pegasys.teku.bls.BLSKeyPair;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.Spec;
import tech.pegasys.teku.spec.SpecMilestone;
import tech.pegasys.teku.spec.TestSpecFactory;
import tech.pegasys.teku.spec.datastructures.execution.versions.electra.DepositRequest;
import tech.pegasys.teku.spec.datastructures.operations.Deposit;
import tech.pegasys.teku.spec.datastructures.operations.DepositData;
import tech.pegasys.teku.spec.datastructures.operations.DepositMessage;
import tech.pegasys.teku.spec.datastructures.state.Checkpoint;
import tech.pegasys.teku.spec.datastructures.state.beaconstate.versions.electra.BeaconStateElectra;
import tech.pegasys.teku.spec.networks.Eth2Network;
import tech.pegasys.teku.spec.schemas.SchemaDefinitionsElectra;
import tech.pegasys.teku.spec.util.DataStructureUtil;

class BluuElectraStakeTest {
  private static final UInt64 STAKE = UInt64.valueOf(1_000_000_000_000_000L);
  private static final Bytes32 CREDENTIALS =
      Bytes32.fromHexString("0x0100000000000000000000001234567890123456789012345678901234567890");
  private static final Bytes32 OTHER_CREDENTIALS =
      Bytes32.fromHexString("0x0200000000000000000000005678901234567890123456789012345678901234");

  private final Spec spec =
      TestSpecFactory.create(
          SpecMilestone.ELECTRA,
          Eth2Network.MINIMAL,
          builder ->
              builder
                  .rawConfig(
                      Map.of(
                          "BLUU_VALIDATOR_STAKE_GWEI", STAKE.toString(),
                          "BLUU_REHEARSAL_ENTRY_VALIDATORS_PER_EPOCH", "2",
                          "BLUU_REHEARSAL_EXIT_VALIDATORS_PER_EPOCH", "1"))
                  .maxEffectiveBalance(STAKE)
                  .electraBuilder(
                      electra ->
                          electra.minActivationBalance(STAKE).maxEffectiveBalanceElectra(STAKE)));
  private final DataStructureUtil data = new DataStructureUtil(spec);

  @Test
  void finalizedRequestsOnlyAdmitOneExactSignedDepositPerDistinctKey() {
    final var genesisKey = data.randomKeyPair();
    final var first = data.randomKeyPair();
    final var second = data.randomKeyPair();
    final var split = data.randomKeyPair();
    final var oversized = data.randomKeyPair();
    final var badCredentials = data.randomKeyPair();
    final var badKey = data.randomKeyPair();
    final UInt64 slot = UInt64.valueOf(spec.getGenesisSpec().getConfig().getSlotsPerEpoch());
    final var genesis =
        (BeaconStateElectra)
            spec.initializeBeaconStateFromEth1(
                Bytes32.ZERO,
                UInt64.ZERO,
                List.of(signedDeposit(genesisKey, STAKE)),
                Optional.empty());
    final var queued =
        (BeaconStateElectra)
            genesis.updated(
                state -> {
                  state.setSlot(slot);
                  spec.getExecutionRequestsProcessor(slot)
                      .processDepositRequests(
                          state,
                          List.of(
                              request(split, CREDENTIALS, STAKE.dividedBy(2), 0),
                              request(split, CREDENTIALS, STAKE.dividedBy(2), 1),
                              request(oversized, CREDENTIALS, STAKE.increment(), 2),
                              request(
                                  badCredentials,
                                  OTHER_CREDENTIALS,
                                  STAKE,
                                  3,
                                  signedDeposit(badCredentials, STAKE)),
                              request(badKey, CREDENTIALS, STAKE, 4, signedDeposit(first, STAKE)),
                              request(first, CREDENTIALS, STAKE, 5),
                              request(first, OTHER_CREDENTIALS, STAKE, 6),
                              request(genesisKey, CREDENTIALS, STAKE, 7),
                              request(second, OTHER_CREDENTIALS, STAKE, 8)));
                  spec.getGenesisSpec().getEpochProcessor().processPendingDeposits(state);
                });
    assertThat(queued.getDepositRequestsStartIndex()).isEqualTo(UInt64.ZERO);
    assertThat(queued.getPendingDeposits()).hasSize(9);
    assertThat(queued.getValidators()).hasSize(1);

    final var processed =
        (BeaconStateElectra)
            queued.updated(
                state -> {
                  state.setFinalizedCheckpoint(new Checkpoint(UInt64.ONE, Bytes32.ZERO));
                  spec.getGenesisSpec().getEpochProcessor().processPendingDeposits(state);
                });
    assertThat(processed.getPendingDeposits()).isEmpty();
    assertThat(processed.getValidators()).hasSize(3);
    assertThat(processed.getValidators().get(0).getPublicKey())
        .isEqualTo(genesisKey.getPublicKey());
    assertThat(processed.getValidators().get(1).getPublicKey()).isEqualTo(first.getPublicKey());
    assertThat(processed.getValidators().get(1).getWithdrawalCredentials()).isEqualTo(CREDENTIALS);
    assertThat(processed.getValidators().get(2).getPublicKey()).isEqualTo(second.getPublicKey());
    assertThat(processed.getValidators().get(2).getWithdrawalCredentials())
        .isEqualTo(OTHER_CREDENTIALS);
    for (int index = 0; index < 3; index++) {
      assertThat(processed.getBalances().getElement(index)).isEqualTo(STAKE);
      assertThat(processed.getValidators().get(index).getEffectiveBalance()).isEqualTo(STAKE);
    }
  }

  @Test
  void genesisIdentityCommitsOnlySuccessfulDistinctSignedKeys() {
    final var first = data.randomKeyPair();
    final var second = data.randomKeyPair();
    final var shortDeposit = data.randomKeyPair();
    final var state =
        (BeaconStateElectra)
            spec.initializeBeaconStateFromEth1(
                Bytes32.ZERO,
                UInt64.ZERO,
                List.of(
                    signedDeposit(first, STAKE),
                    signedDeposit(shortDeposit, STAKE.decrement()),
                    signedDeposit(first, STAKE),
                    signedDeposit(second, STAKE)),
                Optional.empty());
    // Genesis-funded validators do not imply historical EL deposit receipts.
    assertThat(state.getEth1DepositIndex()).isEqualTo(UInt64.ZERO);
    assertThat(state.getEth1Data().getDepositCount()).isEqualTo(state.getEth1DepositIndex());
    assertThat(state.getGenesisValidatorsRoot()).isEqualTo(state.getValidators().hashTreeRoot());
    assertThat(state.getPendingDeposits()).isEmpty();
    assertThat(state.getValidators()).hasSize(2);
    assertThat(state.getValidators().get(0).getPublicKey()).isEqualTo(first.getPublicKey());
    assertThat(state.getValidators().get(1).getPublicKey()).isEqualTo(second.getPublicKey());
    for (int index = 0; index < 2; index++) {
      assertThat(state.getBalances().getElement(index)).isEqualTo(STAKE);
      assertThat(state.getValidators().get(index).getEffectiveBalance()).isEqualTo(STAKE);
      assertThat(state.getValidators().get(index).getActivationEpoch()).isEqualTo(UInt64.ZERO);
    }
  }

  private Deposit signedDeposit(final BLSKeyPair key, final UInt64 amount) {
    return signedDeposit(key, CREDENTIALS, amount);
  }

  private Deposit signedDeposit(
      final BLSKeyPair key, final Bytes32 credentials, final UInt64 amount) {
    final var pubkey = key.getPublicKey();
    final var root =
        spec.getGenesisSpec().miscHelpers().computeDepositSigningRoot(pubkey, credentials, amount);
    return new Deposit(
        new DepositData(
            new DepositMessage(pubkey, credentials, amount), BLS.sign(key.getSecretKey(), root)));
  }

  private DepositRequest request(
      final BLSKeyPair key, final Bytes32 credentials, final UInt64 amount, final long index) {
    return request(key, credentials, amount, index, signedDeposit(key, credentials, amount));
  }

  private DepositRequest request(
      final BLSKeyPair key,
      final Bytes32 credentials,
      final UInt64 amount,
      final long index,
      final Deposit signed) {
    return SchemaDefinitionsElectra.required(spec.getGenesisSpec().getSchemaDefinitions())
        .getDepositRequestSchema()
        .create(
            key.getPublicKey(),
            credentials,
            amount,
            signed.getData().getSignature(),
            UInt64.valueOf(index));
  }
}
