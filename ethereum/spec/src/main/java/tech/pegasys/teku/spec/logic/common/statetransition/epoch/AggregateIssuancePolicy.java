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

package tech.pegasys.teku.spec.logic.common.statetransition.epoch;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import tech.pegasys.teku.infrastructure.crypto.Hash;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;

/** Consensus-bound aggregate schedule. All monetary products use arbitrary precision. */
public final class AggregateIssuancePolicy {
  public static final String ENABLED = "POS_ISSUANCE_ENABLED";
  public static final String ALLOWANCE_GWEI = "POS_ISSUANCE_POST_GENESIS_ALLOWANCE_GWEI";
  public static final String STAGE_EPOCHS = "POS_ISSUANCE_STAGE_EPOCHS";
  public static final String STAGE_WEIGHTS = "POS_ISSUANCE_STAGE_WEIGHTS";
  public static final String GENESIS_EL_GWEI = "POS_ISSUANCE_GENESIS_EL_GWEI";
  public static final String GENESIS_CL_GWEI = "POS_ISSUANCE_GENESIS_CL_GWEI";
  public static final String GENESIS_EL_HASH = "POS_ISSUANCE_GENESIS_EL_HASH";
  public static final Set<String> CONFIG_KEYS =
      Set.of(
          ENABLED,
          ALLOWANCE_GWEI,
          STAGE_EPOCHS,
          STAGE_WEIGHTS,
          GENESIS_EL_GWEI,
          GENESIS_CL_GWEI,
          GENESIS_EL_HASH);
  public static final BigInteger CAP_GWEI = new BigInteger("10000000000000000000");

  private final BigInteger allowance;
  private final long stageEpochs;
  private final List<Long> stageWeights;
  private final long duration;
  private final BigInteger denominator;
  private final UInt64 genesisClGwei;
  private final Bytes32 genesisElHash;
  private final Bytes32 commitment;

  public AggregateIssuancePolicy(
      final UInt64 allowanceGwei,
      final long stageEpochs,
      final List<Long> stageWeights,
      final UInt64 genesisElGwei,
      final UInt64 genesisClGwei,
      final Bytes32 genesisElHash) {
    if (stageEpochs <= 0
        || stageWeights.isEmpty()
        || stageWeights.stream().anyMatch(w -> w == null || w <= 0)) {
      throw new IllegalArgumentException("invalid aggregate issuance schedule");
    }
    this.allowance = allowanceGwei.bigIntegerValue();
    if (!allowance
        .add(genesisElGwei.bigIntegerValue())
        .add(genesisClGwei.bigIntegerValue())
        .equals(CAP_GWEI)) {
      throw new IllegalArgumentException(
          "genesis plus allowance must equal the 10-billion-token cap");
    }
    this.stageEpochs = stageEpochs;
    this.stageWeights = List.copyOf(stageWeights);
    this.duration = Math.multiplyExact(stageEpochs, stageWeights.size());
    this.denominator =
        BigInteger.valueOf(stageEpochs)
            .multiply(
                stageWeights.stream()
                    .map(BigInteger::valueOf)
                    .reduce(BigInteger.ZERO, BigInteger::add));
    this.genesisClGwei = genesisClGwei;
    this.genesisElHash = genesisElHash;
    final String canonical =
        "blue-issuance-v1:"
            + allowance
            + ":"
            + stageEpochs
            + ":"
            + this.stageWeights
            + ":"
            + genesisElGwei
            + ":"
            + genesisClGwei
            + ":"
            + genesisElHash;
    this.commitment = Hash.sha256(Bytes.wrap(canonical.getBytes(StandardCharsets.UTF_8)));
  }

  public static Optional<AggregateIssuancePolicy> fromRawConfig(final Map<String, ?> raw) {
    Object enabled = raw.get(ENABLED);
    if (enabled == null
        || Boolean.FALSE.equals(enabled)
        || "false".equalsIgnoreCase(String.valueOf(enabled))) {
      if (raw.keySet().stream()
          .anyMatch(k -> k.startsWith("POS_ISSUANCE_") && !k.equals(ENABLED))) {
        throw new IllegalArgumentException(
            "issuance parameters supplied without enabling issuance");
      }
      return Optional.empty();
    }
    if (!"true".equalsIgnoreCase(String.valueOf(enabled))) {
      throw new IllegalArgumentException("invalid issuance enable flag");
    }
    if (raw.keySet().stream()
        .anyMatch(k -> k.startsWith("POS_ISSUANCE_") && !CONFIG_KEYS.contains(k))) {
      throw new IllegalArgumentException("unknown issuance configuration key");
    }
    try {
      List<Long> weights = new ArrayList<>();
      for (String part : String.valueOf(raw.get(STAGE_WEIGHTS)).split(",", -1)) {
        weights.add(Long.parseLong(part.trim()));
      }
      return Optional.of(
          new AggregateIssuancePolicy(
              UInt64.valueOf(String.valueOf(raw.get(ALLOWANCE_GWEI))),
              Long.parseLong(String.valueOf(raw.get(STAGE_EPOCHS))),
              weights,
              UInt64.valueOf(String.valueOf(raw.get(GENESIS_EL_GWEI))),
              UInt64.valueOf(String.valueOf(raw.get(GENESIS_CL_GWEI))),
              Bytes32.fromHexString(String.valueOf(raw.get(GENESIS_EL_HASH)))));
    } catch (RuntimeException e) {
      throw new IllegalArgumentException(
          "invalid configuration-bound aggregate issuance policy", e);
    }
  }

  public UInt64 cumulativeAllowance(final UInt64 completedEpochs) {
    long clamped = completedEpochs.min(UInt64.valueOf(duration)).longValue();
    BigInteger weightedEpochs = BigInteger.ZERO;
    for (int stage = 0; stage < stageWeights.size(); stage++) {
      long inStage =
          Math.max(
              0, Math.min(stageEpochs, clamped - Math.multiplyExact((long) stage, stageEpochs)));
      weightedEpochs =
          weightedEpochs.add(
              BigInteger.valueOf(inStage).multiply(BigInteger.valueOf(stageWeights.get(stage))));
    }
    return UInt64.valueOf(allowance.multiply(weightedEpochs).divide(denominator));
  }

  public UInt64 allowance() {
    return UInt64.valueOf(allowance);
  }

  public UInt64 genesisClGwei() {
    return genesisClGwei;
  }

  public Bytes32 genesisElHash() {
    return genesisElHash;
  }

  public Bytes32 commitment() {
    return commitment;
  }

  /** Zero participation leaves the entire budget unissued. */
  public static List<UInt64> allocate(final UInt64 budget, final List<UInt64> weights) {
    BigInteger total =
        weights.stream().map(UInt64::bigIntegerValue).reduce(BigInteger.ZERO, BigInteger::add);
    List<UInt64> amounts = new ArrayList<>();
    List<Part> parts = new ArrayList<>();
    BigInteger assigned = BigInteger.ZERO;
    for (int i = 0; i < weights.size(); i++) {
      BigInteger numerator = budget.bigIntegerValue().multiply(weights.get(i).bigIntegerValue());
      BigInteger floor = total.signum() == 0 ? BigInteger.ZERO : numerator.divide(total);
      amounts.add(UInt64.valueOf(floor));
      assigned = assigned.add(floor);
      if (!weights.get(i).isZero()) {
        parts.add(new Part(i, numerator.remainder(total)));
      }
    }
    if (total.signum() == 0) {
      return List.copyOf(amounts);
    }
    int remainder = budget.bigIntegerValue().subtract(assigned).intValueExact();
    parts.sort(
        Comparator.<Part, BigInteger>comparing(Part::remainder)
            .reversed()
            .thenComparingInt(Part::index));
    for (int i = 0; i < remainder; i++) {
      int index = parts.get(i).index();
      amounts.set(index, amounts.get(index).increment());
    }
    return List.copyOf(amounts);
  }

  private record Part(int index, BigInteger remainder) {}
}
