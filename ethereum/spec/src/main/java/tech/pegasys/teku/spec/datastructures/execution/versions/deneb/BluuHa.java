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

package tech.pegasys.teku.spec.datastructures.execution.versions.deneb;

import static com.google.common.base.Preconditions.checkArgument;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import tech.pegasys.teku.infrastructure.ssz.SszData;
import tech.pegasys.teku.infrastructure.ssz.collections.SszByteList;
import tech.pegasys.teku.infrastructure.ssz.collections.SszByteVector;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszBytes32;
import tech.pegasys.teku.infrastructure.ssz.schema.collections.SszByteListSchema;
import tech.pegasys.teku.infrastructure.ssz.schema.collections.SszByteVectorSchema;

final class BluuHa {
  private BluuHa() {}

  static final SszByteVectorSchema<SszByteVector> PROOF_SCHEMA = SszByteVectorSchema.create(198);
  static final SszByteListSchema<SszByteList> V2_RECORD_SCHEMA =
      SszByteListSchema.create(BluuApprovalCertificate.MAX_RECORD_BYTES);
  private static final SszData[] ABSENT = new SszData[0];

  static SszData[] fields(final SszData[] extension, final SszData... legacy) {
    if (extension.length == 0) {
      return legacy;
    }
    final SszData[] result = Arrays.copyOf(legacy, legacy.length + extension.length);
    System.arraycopy(extension, 0, result, legacy.length, extension.length);
    return result;
  }

  static SszData[] headerFields(
      final boolean enabled, final Optional<Bytes32> root, final Optional<Bytes32> bundleRoot) {
    checkArgument(
        enabled == root.isPresent() && enabled == bundleRoot.isPresent(),
        "bluuApproval header fields disagree with schema");
    return enabled
        ? new SszData[] {SszBytes32.of(root.orElseThrow()), SszBytes32.of(bundleRoot.orElseThrow())}
        : ABSENT;
  }

  static SszData[] payloadFields(
      final ExecutionPayloadSchemaDeneb schema,
      final Bytes32 root,
      final List<Bytes> proofs,
      final int transactions) {
    final boolean enabled = schema.isBluuHaEnabled();
    checkArgument(
        enabled == (root != null) && enabled == (proofs != null),
        "bluuApproval payload fields disagree with schema");
    if (!enabled) {
      return ABSENT;
    }
    if (schema.getBluuHaVersion() == 2) {
      BluuApprovalCertificate.validateBundle(proofs, transactions, schema.isBluuHaBootstrap());
      final var bundle = schema.getBluuV2BundleSchema();
      return new SszData[] {
        SszBytes32.of(root),
        proofs.stream().map(V2_RECORD_SCHEMA::fromBytes).collect(bundle.collector())
      };
    }
    final var bundle = schema.getBluuBundleSchema();
    checkArgument(
        proofs.size() <= bundle.getMaxLength() && proofs.size() == transactions,
        "Invalid bluuApproval proof count");
    for (final Bytes proof : proofs) {
      checkArgument(proof != null && proof.size() == 198, "Invalid bluuApproval proof length");
    }
    return new SszData[] {
      SszBytes32.of(root), proofs.stream().map(PROOF_SCHEMA::fromBytes).collect(bundle.collector())
    };
  }
}
