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

import java.util.List;
import java.util.Optional;
import org.apache.tuweni.bytes.Bytes;
import org.apache.tuweni.bytes.Bytes32;
import org.apache.tuweni.units.bigints.UInt256;
import tech.pegasys.teku.infrastructure.bytes.Bytes20;
import tech.pegasys.teku.infrastructure.ssz.SszData;
import tech.pegasys.teku.infrastructure.ssz.SszList;
import tech.pegasys.teku.infrastructure.ssz.collections.SszByteList;
import tech.pegasys.teku.infrastructure.ssz.collections.SszByteVector;
import tech.pegasys.teku.infrastructure.ssz.impl.AbstractSszImmutableContainer;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszBytes32;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszUInt256;
import tech.pegasys.teku.infrastructure.ssz.primitive.SszUInt64;
import tech.pegasys.teku.infrastructure.ssz.tree.TreeNode;
import tech.pegasys.teku.infrastructure.unsigned.UInt64;
import tech.pegasys.teku.spec.datastructures.execution.Transaction;
import tech.pegasys.teku.spec.datastructures.execution.versions.capella.Withdrawal;

public class ExecutionPayloadDenebImpl extends AbstractSszImmutableContainer
    implements ExecutionPayloadDeneb {

  public ExecutionPayloadDenebImpl(
      final ExecutionPayloadSchemaDeneb schema, final TreeNode backingNode) {
    super(schema, backingNode);
  }

  public ExecutionPayloadDenebImpl(
      final ExecutionPayloadSchemaDeneb schema,
      final SszBytes32 parentHash,
      final SszByteVector feeRecipient,
      final SszBytes32 stateRoot,
      final SszBytes32 receiptsRoot,
      final SszByteVector logsBloom,
      final SszBytes32 prevRandao,
      final SszUInt64 blockNumber,
      final SszUInt64 gasLimit,
      final SszUInt64 gasUsed,
      final SszUInt64 timestamp,
      final SszByteList extraData,
      final SszUInt256 baseFeePerGas,
      final SszBytes32 blockHash,
      final SszList<Transaction> transactions,
      final SszList<Withdrawal> withdrawals,
      final SszUInt64 blobGasUsed,
      final SszUInt64 excessBlobGas,
      final SszData[] extension) {
    super(
        schema,
        BluuHa.fields(
            extension,
            parentHash,
            feeRecipient,
            stateRoot,
            receiptsRoot,
            logsBloom,
            prevRandao,
            blockNumber,
            gasLimit,
            gasUsed,
            timestamp,
            extraData,
            baseFeePerGas,
            blockHash,
            transactions,
            withdrawals,
            blobGasUsed,
            excessBlobGas));
  }

  @Override
  public Optional<Bytes32> getBluuApprovalRoot() {
    return getSchema().isBluuHaEnabled()
        ? Optional.of(this.<SszBytes32>getAny(17).get())
        : Optional.empty();
  }

  @Override
  public Optional<Bytes32> getBluuApprovalBundleSszRoot() {
    return getSchema().isBluuHaEnabled()
        ? Optional.of(getAny(18).hashTreeRoot())
        : Optional.empty();
  }

  @Override
  public boolean isDefaultPayload() {
    return super.isDefault();
  }

  @Override
  public Optional<Bytes32> getOptionalWithdrawalsRoot() {
    return Optional.of(getWithdrawals().hashTreeRoot());
  }

  @Override
  public ExecutionPayloadSchemaDeneb getSchema() {
    return (ExecutionPayloadSchemaDeneb) super.getSchema();
  }

  @Override
  public Bytes32 getParentHash() {
    return this.<SszBytes32>getAny(0).get();
  }

  @Override
  public Bytes20 getFeeRecipient() {
    return Bytes20.leftPad(this.<SszByteVector>getAny(1).getBytes());
  }

  @Override
  public Bytes32 getStateRoot() {
    return this.<SszBytes32>getAny(2).get();
  }

  @Override
  public Bytes32 getReceiptsRoot() {
    return this.<SszBytes32>getAny(3).get();
  }

  @Override
  public Bytes getLogsBloom() {
    return this.<SszByteVector>getAny(4).getBytes();
  }

  @Override
  public Bytes32 getPrevRandao() {
    return this.<SszBytes32>getAny(5).get();
  }

  @Override
  public UInt64 getBlockNumber() {
    return this.<SszUInt64>getAny(6).get();
  }

  @Override
  public UInt64 getGasLimit() {
    return this.<SszUInt64>getAny(7).get();
  }

  @Override
  public UInt64 getGasUsed() {
    return this.<SszUInt64>getAny(8).get();
  }

  @Override
  public UInt64 getTimestamp() {
    return this.<SszUInt64>getAny(9).get();
  }

  @Override
  public Bytes getExtraData() {
    return this.<SszByteList>getAny(10).getBytes();
  }

  @Override
  public UInt256 getBaseFeePerGas() {
    return this.<SszUInt256>getAny(11).get();
  }

  @Override
  public Bytes32 getBlockHash() {
    return this.<SszBytes32>getAny(12).get();
  }

  @Override
  public SszList<Transaction> getTransactions() {
    return this.<SszList<Transaction>>getAny(13);
  }

  @Override
  public SszList<Withdrawal> getWithdrawals() {
    return this.<SszList<Withdrawal>>getAny(14);
  }

  @Override
  public UInt64 getBlobGasUsed() {
    return this.<SszUInt64>getAny(15).get();
  }

  @Override
  public UInt64 getExcessBlobGas() {
    return this.<SszUInt64>getAny(16).get();
  }

  @Override
  public Optional<List<Bytes>> getBluuApprovalBundle() {
    if (getSchema().getBluuHaVersion() == 2) {
      return Optional.of(
          this.<SszList<SszByteList>>getAny(18).stream().map(SszByteList::getBytes).toList());
    }
    return getSchema().isBluuHaEnabled()
        ? Optional.of(
            this.<SszList<SszByteVector>>getAny(18).stream().map(SszByteVector::getBytes).toList())
        : Optional.empty();
  }

  @Override
  public List<TreeNode> getUnblindedTreeNodes() {
    if (getSchema().isBluuHaEnabled()) {
      return List.of(
          getTransactions().getBackingNode(),
          getWithdrawals().getBackingNode(),
          getAny(18).getBackingNode());
    }
    return List.of(getTransactions().getBackingNode(), getWithdrawals().getBackingNode());
  }
}
