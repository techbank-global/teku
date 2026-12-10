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

package tech.pegasys.teku.ethereum.executionclient.serialization;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonMappingException;
import java.io.IOException;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import tech.pegasys.teku.spec.datastructures.execution.versions.deneb.BluuApprovalCertificate;

public abstract class BluuDataDeserializer<T> extends JsonDeserializer<T> {
  protected Bytes read(final JsonParser parser, final int length) throws IOException {
    return read(parser, length, length, length + " bytes");
  }

  protected Bytes read(
      final JsonParser parser, final int minLength, final int maxLength, final String expectation)
      throws IOException {
    final String text = parser.getValueAsString();
    if (!parser.hasToken(JsonToken.VALUE_STRING)
        || text == null
        || text.length() < 2 + 2 * minLength
        || text.length() > 2 + 2 * maxLength
        || (text.length() & 1) != 0
        || !text.startsWith("0x")) {
      throw JsonMappingException.from(
          parser, "Invalid bluuApproval hex data: expected 0x-prefixed " + expectation);
    }
    return Bytes.fromHexString(text.substring(2));
  }

  public static final class Root extends BluuDataDeserializer<Bytes32> {
    @Override
    public Bytes32 deserialize(final JsonParser parser, final DeserializationContext context)
        throws IOException {
      return Bytes32.wrap(read(parser, 32));
    }
  }

  public static final class Proof extends BluuDataDeserializer<Bytes> {
    @Override
    public Bytes deserialize(final JsonParser parser, final DeserializationContext context)
        throws IOException {
      return read(
          parser,
          BluuApprovalCertificate.MIN_RECORD_BYTES,
          BluuApprovalCertificate.MAX_RECORD_BYTES,
          "198 bytes or a bounded v2 record");
    }
  }
}
