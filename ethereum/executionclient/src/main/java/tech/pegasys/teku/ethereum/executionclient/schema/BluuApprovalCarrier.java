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
import tech.pegasys.teku.spec.datastructures.execution.versions.deneb.BluuApprovalCertificate;

/** Structural checks only. Signature recovery belongs to Geth. */
public final class BluuApprovalCarrier {
  private static final int FIXED_PROOF_BYTES = 198;

  private BluuApprovalCarrier() {}

  public static final class InvalidBluuCarrier extends IllegalArgumentException {
    public InvalidBluuCarrier(final String message) {
      super(message);
    }
  }

  private static boolean isDynamicBundle(final List<Bytes> proofs) {
    return !proofs.isEmpty()
        && proofs.getFirst() != null
        && proofs.getFirst().size() != FIXED_PROOF_BYTES;
  }

  static void requireVersion(final List<Bytes> proofs, final int version) {
    if (proofs != null && !proofs.isEmpty() && isDynamicBundle(proofs) != (version == 2)) {
      throw new InvalidBluuCarrier(
          "bluuApprovalBundle proof format does not match BLUU_HA_VERSION");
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
      // The Engine DTO has no chain config. Check a single, uniform format here and match it to
      // the configured schema when converting to or from the internal payload.
      if (isDynamicBundle(bluuApprovalBundle)) {
        try {
          BluuApprovalCertificate.validateBundle(bluuApprovalBundle, transactionCount);
        } catch (final IllegalArgumentException e) {
          throw new InvalidBluuCarrier(e.getMessage());
        }
      } else if (!bluuApprovalBundle.isEmpty()) {
        // Empty bundles with transactions require the schema-aware check in ExecutionPayloadV3.
        validateFixedBundle(bluuApprovalBundle, transactionCount);
      }
      final BytesValueRLPOutput rlp = new BytesValueRLPOutput();
      rlp.startList();
      for (final Bytes proof : bluuApprovalBundle) {
        rlp.writeBytes(proof);
      }
      rlp.endList();
      if (!Hash.keccak256(rlp.encoded()).equals(bluuApprovalRoot)) {
        throw new InvalidBluuCarrier("bluuApprovalRoot differs from Keccak256(RLP(bundle))");
      }
    }
    return bluuApprovalBundle == null ? null : List.copyOf(bluuApprovalBundle);
  }

  private static void validateFixedBundle(final List<Bytes> bundle, final int transactionCount) {
    if (transactionCount != bundle.size()) {
      throw new InvalidBluuCarrier("bluuApprovalBundle must have one proof per transaction");
    }
    for (final Bytes proof : bundle) {
      if (proof == null || proof.size() != FIXED_PROOF_BYTES) {
        throw new InvalidBluuCarrier("Invalid bluuApprovalBundle proof length");
      }
      // Each entry is 66 bytes: a roster index plus a 65-byte secp256k1 signature.
      // Geth verifies the signature against the execution-parent roster.
      final int a = proof.get(0) & 0xff;
      final int b = proof.get(66) & 0xff;
      final int c = proof.get(132) & 0xff;
      if (!(a < b && b < c && c < 5)) {
        throw new InvalidBluuCarrier("Invalid bluuApprovalBundle roster indices");
      }
    }
  }
}
