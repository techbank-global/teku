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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.junit.jupiter.api.Test;

class BluuApprovalCarrierTest {
  @Test
  void commitsToProofOrderUsingLongRlpListEncoding() {
    final Bytes a =
        Bytes.fromHexString("00" + "00".repeat(65) + "01" + "11".repeat(65) + "02" + "22".repeat(65));
    final Bytes b =
        Bytes.fromHexString("01" + "bb".repeat(65) + "02" + "aa".repeat(65) + "04" + "cc".repeat(65));
    // Independent go-ethereum keccak256(rlp([a, b])).
    final Bytes32 root =
        Bytes32.fromHexString("0x6f441513fcaafa86c5f2d239b734264a2cd3862070a016a8ec92cd6b79d43b74");
    assertThat(BluuApprovalCarrier.validatedBundle(root, List.of(a, b), 2)).containsExactly(a, b);
    assertThatThrownBy(() -> BluuApprovalCarrier.validatedBundle(root, List.of(b, a), 2))
        .hasMessageContaining("Keccak");
  }

  @Test
  void old65ByteStrideIsNotAnIndex() {
    final byte[] raw = new byte[198];
    raw[65] = 1;
    raw[130] = 2;
    assertThatThrownBy(
            () -> BluuApprovalCarrier.validatedBundle(Bytes32.ZERO, List.of(Bytes.wrap(raw)), 1))
        .hasMessageContaining("roster indices");
  }
}
