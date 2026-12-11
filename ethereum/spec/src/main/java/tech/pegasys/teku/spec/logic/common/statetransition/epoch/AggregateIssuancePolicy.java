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
  public static final String HALVING_EPOCHS = "POS_ISSUANCE_HALVING_EPOCHS";
  public static final String INITIAL_EPOCH_GWEI = "POS_ISSUANCE_INITIAL_EPOCH_GWEI";
  private static final int FINAL_HALVING = 10;
  public static final String GENESIS_EL_GWEI = "POS_ISSUANCE_GENESIS_EL_GWEI";
  public static final String GENESIS_CL_GWEI = "POS_ISSUANCE_GENESIS_CL_GWEI";
  public static final String GENESIS_EL_HASH = "POS_ISSUANCE_GENESIS_EL_HASH";
  public static final Set<String> CONFIG_KEYS =
      Set.of(
          ENABLED,
          ALLOWANCE_GWEI,
          STAGE_EPOCHS,
          STAGE_WEIGHTS,
          HALVING_EPOCHS,
          INITIAL_EPOCH_GWEI,
          GENESIS_EL_GWEI,
          GENESIS_CL_GWEI,
          GENESIS_EL_HASH);
  public static final BigInteger CAP_GWEI = new BigInteger("10000000000000000000");

  private final BigInteger allowance;
  private final long stageEpochs;
  private final List<Long> stageWeights;
  private final long duration;
  private final BigInteger denominator;
  private final List<Long> halvingEpochs;
  private final BigInteger initialEpochGwei;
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
    this(
        allowanceGwei,
        stageEpochs,
        stageWeights,
        List.of(),
        BigInteger.ZERO,
        genesisElGwei,
        genesisClGwei,
        genesisElHash);
  }

  private AggregateIssuancePolicy(
      final UInt64 allowanceGwei,
      final long stageEpochs,
      final List<Long> stageWeights,
      final List<Long> halvingEpochs,
      final BigInteger initialEpochGwei,
      final UInt64 genesisElGwei,
      final UInt64 genesisClGwei,
      final Bytes32 genesisElHash) {
    this.halvingEpochs = List.copyOf(halvingEpochs);
    this.initialEpochGwei = initialEpochGwei;
    final boolean calendar = !halvingEpochs.isEmpty();
    if (calendar) {
      if (halvingEpochs.size() != FINAL_HALVING
          || initialEpochGwei.shiftRight(FINAL_HALVING).signum() <= 0) {
        throw new IllegalArgumentException("invalid calendar issuance schedule");
      }
      long previous = 0;
      for (long epoch : halvingEpochs) {
        if (epoch <= previous) {
          throw new IllegalArgumentException("halving epochs must be positive and increasing");
        }
        previous = epoch;
      }
    } else if (stageEpochs <= 0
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
        (calendar ? "bluu-issuance-v2:" : "bluu-issuance-v1:")
            + allowance
            + ":"
            + (calendar
                ? initialEpochGwei + ":" + this.halvingEpochs
                : stageEpochs + ":" + this.stageWeights)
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
      final boolean calendar =
          raw.containsKey(HALVING_EPOCHS) || raw.containsKey(INITIAL_EPOCH_GWEI);
      if (calendar && (raw.containsKey(STAGE_WEIGHTS) || raw.containsKey(STAGE_EPOCHS))) {
        throw new IllegalArgumentException("calendar and fixed-stage issuance cannot be combined");
      }
      final List<Long> stages =
          List.of(String.valueOf(raw.get(calendar ? HALVING_EPOCHS : STAGE_WEIGHTS)).split(",", -1))
              .stream()
              .map(part -> Long.parseLong(part.trim()))
              .toList();
      return Optional.of(
          new AggregateIssuancePolicy(
              UInt64.valueOf(String.valueOf(raw.get(ALLOWANCE_GWEI))),
              calendar ? 0 : Long.parseLong(String.valueOf(raw.get(STAGE_EPOCHS))),
              calendar ? List.of() : stages,
              calendar ? stages : List.of(),
              calendar
                  ? UInt64.valueOf(String.valueOf(raw.get(INITIAL_EPOCH_GWEI))).bigIntegerValue()
                  : BigInteger.ZERO,
              UInt64.valueOf(String.valueOf(raw.get(GENESIS_EL_GWEI))),
              UInt64.valueOf(String.valueOf(raw.get(GENESIS_CL_GWEI))),
              Bytes32.fromHexString(String.valueOf(raw.get(GENESIS_EL_HASH)))));
    } catch (RuntimeException e) {
      throw new IllegalArgumentException(
          "invalid configuration-bound aggregate issuance policy", e);
    }
  }

  public UInt64 cumulativeAllowance(final UInt64 completedEpochs) {
    if (!halvingEpochs.isEmpty()) {
      return UInt64.valueOf(calendarAccrual(completedEpochs).min(allowance));
    }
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

  public UInt64 settlementBudget(final UInt64 completedEpochs, final UInt64 issued) {
    if (halvingEpochs.isEmpty()) {
      return cumulativeAllowance(completedEpochs).minus(issued);
    }
    // Missing participation never increases a subsequent calendar reward.
    final UInt64 payoutEpoch = completedEpochs.minus(UInt64.ONE);
    int halvings = 0;
    for (long boundary : halvingEpochs) {
      if (payoutEpoch.isLessThan(UInt64.valueOf(boundary))) {
        break;
      }
      halvings++;
    }
    final BigInteger scheduled = initialEpochGwei.shiftRight(halvings);
    return UInt64.valueOf(scheduled.min(allowance.subtract(issued.bigIntegerValue())));
  }

  private BigInteger calendarAccrual(final UInt64 completedEpochs) {
    final BigInteger completed = completedEpochs.bigIntegerValue();
    BigInteger accrued = BigInteger.ZERO;
    BigInteger start = BigInteger.ZERO;
    for (int i = 0; i < FINAL_HALVING; i++) {
      final BigInteger end = completed.min(BigInteger.valueOf(halvingEpochs.get(i)));
      accrued = accrued.add(end.subtract(start).multiply(initialEpochGwei.shiftRight(i)));
      start = end;
    }
    return accrued.add(
        completed.subtract(start).multiply(initialEpochGwei.shiftRight(FINAL_HALVING)));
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
