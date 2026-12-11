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

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import java.util.List;
import java.util.Objects;
import org.apache.tuweni.bytes.Bytes32;
import org.apache.tuweni.bytes.Bytes48;
import tech.pegasys.teku.ethereum.executionclient.serialization.BytesSerializer;
import tech.pegasys.teku.ethereum.executionclient.serialization.UInt64AsHexSerializer;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;

/** Outbound paired Engine request. Construction alone does not authenticate the snapshot. */
public record BluuApprovalContextV1(
    @JsonSerialize(using = BytesSerializer.class) Bytes32 parentHash,
    @JsonSerialize(using = UInt64AsHexSerializer.class) UInt64 timestamp,
    @JsonSerialize(using = BytesSerializer.class) Bytes32 parentBeaconBlockRoot,
    @JsonSerialize(using = UInt64AsHexSerializer.class) UInt64 epoch,
    @JsonSerialize(using = BytesSerializer.class) Bytes32 randao,
    List<Member> eligible) {
  // The compact constructor implicitly declares the parameters.
  @SuppressWarnings("MethodInputParametersMustBeFinal")
  public BluuApprovalContextV1 {
    Objects.requireNonNull(parentHash);
    Objects.requireNonNull(timestamp);
    Objects.requireNonNull(parentBeaconBlockRoot);
    Objects.requireNonNull(epoch);
    Objects.requireNonNull(randao);
    eligible = List.copyOf(eligible);
    for (int i = 1; i < eligible.size(); i++) {
      if (!eligible.get(i - 1).index().isLessThan(eligible.get(i).index())) {
        throw new IllegalArgumentException("Eligible validator indices must increase strictly");
      }
    }
  }

  public record Member(
      @JsonSerialize(using = UInt64AsHexSerializer.class) UInt64 index,
      @JsonSerialize(using = BytesSerializer.class) Bytes48 publicKey) {
    @SuppressWarnings("MethodInputParametersMustBeFinal")
    public Member {
      Objects.requireNonNull(index);
      Objects.requireNonNull(publicKey);
    }
  }
}
