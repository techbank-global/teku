/*
 * Copyright (c) 2026 Consensys Incorporated. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package tech.pegasys.teku.spec.datastructures.execution.versions.deneb;

import static com.google.common.base.Preconditions.checkArgument;

import java.util.List;
import org.apache.tuweni.bytes.Bytes;

/** Structural validation for Bluu HA v2. The EL validates signatures and quorum. */
public final class BluuApprovalCertificate {
  private static final int SIGNATURE_BYTES = 65;
  private static final int VOTE_BYTES = Short.BYTES + SIGNATURE_BYTES;
  private static final int MIN_VOTES = 3;
  private static final int MAX_VOTES = 171;
  private static final int MAX_SEAT_ID = 256;
  private static final int LIVENESS_TAG = 0x01;
  public static final int MIN_RECORD_BYTES = Byte.BYTES + VOTE_BYTES;
  public static final int MAX_RECORD_BYTES = Byte.BYTES + MAX_SEAT_ID * VOTE_BYTES;
  public static final int MAX_RECORDS = 2048;
  private static final int MAX_BUNDLE_BYTES = 1024 * 1024;

  private BluuApprovalCertificate() {}

  public static void validateBundle(final List<Bytes> proofs, final int transactionCount) {
    validateBundle(proofs, transactionCount, false);
  }

  public static void validateBundle(
      final List<Bytes> proofs, final int transactionCount, final boolean bootstrap) {
    // Only Geth knows the parent registry phase and can reject an empty bundle after activation.
    if (bootstrap && proofs.isEmpty()) {
      return;
    }
    if (transactionCount == 0) {
      checkArgument(proofs.size() <= 1, "Expected at most one Bluu HA v2 liveness record");
      if (!proofs.isEmpty()) {
        final Bytes record = proofs.getFirst();
        checkArgument(
            hasVoteCount(record, Byte.BYTES, 1, MAX_SEAT_ID) && record.get(0) == LIVENESS_TAG,
            "Invalid Bluu HA v2 liveness record");
        // One bounded liveness record is always below the aggregate byte cap.
        validateSeatIds(record, Byte.BYTES);
      }
      return;
    }
    checkArgument(
        proofs.size() == transactionCount,
        "bluuApprovalBundle must have one proof per transaction");
    checkArgument(proofs.size() <= MAX_RECORDS, "Too many bluuApprovalBundle records");
    int totalBytes = 0;
    for (final Bytes proof : proofs) {
      checkArgument(
          hasVoteCount(proof, 0, MIN_VOTES, MAX_VOTES), "Invalid Bluu HA v2 certificate length");
      totalBytes += proof.size();
      checkArgument(totalBytes <= MAX_BUNDLE_BYTES, "bluuApprovalBundle exceeds 1 MiB");
      validateSeatIds(proof, 0);
    }
  }

  private static boolean hasVoteCount(
      final Bytes record, final int prefixLength, final int minVotes, final int maxVotes) {
    if (record == null) {
      return false;
    }
    final int voteBytes = record.size() - prefixLength;
    return voteBytes >= minVotes * VOTE_BYTES
        && voteBytes <= maxVotes * VOTE_BYTES
        && voteBytes % VOTE_BYTES == 0;
  }

  private static void validateSeatIds(final Bytes record, final int prefixLength) {
    int previousSeat = 0;
    for (int offset = prefixLength; offset < record.size(); offset += VOTE_BYTES) {
      final int seat = ((record.get(offset) & 0xff) << Byte.SIZE) | (record.get(offset + 1) & 0xff);
      checkArgument(
          seat > previousSeat && seat <= MAX_SEAT_ID,
          "Bluu HA v2 seat IDs must be strictly increasing in 1..256");
      previousSeat = seat;
    }
  }
}
