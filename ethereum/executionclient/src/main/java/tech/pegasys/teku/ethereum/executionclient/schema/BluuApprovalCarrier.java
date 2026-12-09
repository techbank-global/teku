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

package tech.pegasys.teku.ethereum.executionclient.schema;

import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.hyperledger.besu.ethereum.rlp.BytesValueRLPOutput;
import tech.pegasys.teku.infrastructure.crypto.Hash;

/** Structural checks only; registry membership and Ed25519 verification belong to the EL. */
public final class BluuApprovalCarrier {
  private BluuApprovalCarrier() {}

  public static final class InvalidBluuCarrier extends IllegalArgumentException {
    public InvalidBluuCarrier(final String message) {
      super(message);
    }
  }

  static List<Bytes> validatedBundle(
      final Bytes32 bluuApprovalRoot,
      final List<Bytes> bluuApprovalBundle,
      final int transactionCount) {
    if ((bluuApprovalBundle == null) != (bluuApprovalRoot == null)) {
      throw new InvalidBluuCarrier("bluuApprovalRoot and bluuApprovalBundle must be paired");
    }
    if (bluuApprovalBundle != null) {
      if (transactionCount != bluuApprovalBundle.size()) {
        throw new InvalidBluuCarrier("bluuApprovalBundle must have one proof per transaction");
      }
      final BytesValueRLPOutput rlp = new BytesValueRLPOutput();
      rlp.startList();
      for (final Bytes proof : bluuApprovalBundle) {
        if (proof == null || proof.size() != 195) {
          throw new InvalidBluuCarrier("Invalid bluuApprovalBundle proof length");
        }
        // Each 65-byte entry is a roster index followed by an Ed25519 signature.
        // Geth independently verifies the signatures against execution-parent registry state.
        final int a = proof.get(0) & 0xff;
        final int b = proof.get(65) & 0xff;
        final int c = proof.get(130) & 0xff;
        if (!(a < b && b < c && c < 5)) {
          throw new InvalidBluuCarrier("Invalid bluuApprovalBundle roster indices");
        }
        rlp.writeBytes(proof);
      }
      rlp.endList();
      if (!Hash.keccak256(rlp.encoded()).equals(bluuApprovalRoot)) {
        throw new InvalidBluuCarrier("bluuApprovalRoot differs from Keccak256(RLP(bundle))");
      }
    }
    return bluuApprovalBundle == null ? null : List.copyOf(bluuApprovalBundle);
  }
}
