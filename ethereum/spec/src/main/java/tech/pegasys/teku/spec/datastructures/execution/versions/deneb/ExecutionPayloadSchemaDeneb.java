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

import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.BASE_FEE_PER_GAS;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.BLOB_GAS_USED;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.BLOCK_HASH;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.BLOCK_NUMBER;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.EXCESS_BLOB_GAS;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.EXTRA_DATA;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.FEE_RECIPIENT;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.GAS_LIMIT;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.GAS_USED;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.LOGS_BLOOM;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.PARENT_HASH;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.PREV_RANDAO;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.RECEIPTS_ROOT;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.STATE_ROOT;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.TIMESTAMP;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.TRANSACTIONS;
import static tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadFields.WITHDRAWALS;
import static tech.pegasys.teku.spec.schemas.registry.SchemaTypes.TRANSACTIONS_SCHEMA;
import static tech.pegasys.teku.spec.schemas.registry.SchemaTypes.TRANSACTION_SCHEMA;

import it.unimi.dsi.fastutil.longs.LongList;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import tech.pegasys.teku.infrastructure.bytes.Bytes20;
import tech.pegasys.teku.infrastructure.ssz.SszList;
import tech.pegasys.teku.infrastructure.ssz.collections.SszByteList;
import tech.pegasys.teku.infrastructure.ssz.collections.SszByteVector;
import tech.pegasys.teku.infrastructure.ssz.schema.SszListSchema;
import tech.pegasys.teku.infrastructure.ssz.schema.SszPrimitiveSchemas;
import tech.pegasys.teku.infrastructure.ssz.schema.collections.SszByteListSchema;
import tech.pegasys.teku.infrastructure.ssz.schema.collections.SszByteVectorSchema;
import tech.pegasys.teku.infrastructure.ssz.schema.impl.AbstractSszContainerSchema;
import tech.pegasys.teku.infrastructure.ssz.tree.TreeNode;
import tech.pegasys.teku.spec.config.SpecConfigDeneb;
import tech.pegasys.teku.spec.datastructures.execution.ExecutionPayload;
import tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadBuilder;
import tech.pegasys.teku.spec.datastructures.execution.ExecutionPayloadSchema;
import tech.pegasys.teku.spec.datastructures.execution.Transaction;
import tech.pegasys.teku.spec.datastructures.execution.versions.capella.Withdrawal;
import tech.pegasys.teku.spec.datastructures.execution.versions.capella.WithdrawalSchema;
import tech.pegasys.teku.spec.schemas.registry.SchemaRegistry;

public class ExecutionPayloadSchemaDeneb
    extends AbstractSszContainerSchema<ExecutionPayloadDenebImpl>
    implements ExecutionPayloadSchema<ExecutionPayloadDenebImpl> {

  private final ExecutionPayloadDenebImpl defaultExecutionPayload;
  private final SszByteListSchema<Transaction> transactionSchema;
  private final int bluuHaVersion;
  private final boolean bluuHaBootstrap;

  private static List<NamedSchema<?>> fields(
      final SpecConfigDeneb specConfig, final SchemaRegistry schemaRegistry) {
    final List<NamedSchema<?>> fields =
        new ArrayList<>(
            List.of(
                namedSchema(PARENT_HASH, SszPrimitiveSchemas.BYTES32_SCHEMA),
                namedSchema(FEE_RECIPIENT, SszByteVectorSchema.create(Bytes20.SIZE)),
                namedSchema(STATE_ROOT, SszPrimitiveSchemas.BYTES32_SCHEMA),
                namedSchema(RECEIPTS_ROOT, SszPrimitiveSchemas.BYTES32_SCHEMA),
                namedSchema(
                    LOGS_BLOOM, SszByteVectorSchema.create(specConfig.getBytesPerLogsBloom())),
                namedSchema(PREV_RANDAO, SszPrimitiveSchemas.BYTES32_SCHEMA),
                namedSchema(BLOCK_NUMBER, SszPrimitiveSchemas.UINT64_SCHEMA),
                namedSchema(GAS_LIMIT, SszPrimitiveSchemas.UINT64_SCHEMA),
                namedSchema(GAS_USED, SszPrimitiveSchemas.UINT64_SCHEMA),
                namedSchema(TIMESTAMP, SszPrimitiveSchemas.UINT64_SCHEMA),
                namedSchema(
                    EXTRA_DATA, SszByteListSchema.create(specConfig.getMaxExtraDataBytes())),
                namedSchema(BASE_FEE_PER_GAS, SszPrimitiveSchemas.UINT256_SCHEMA),
                namedSchema(BLOCK_HASH, SszPrimitiveSchemas.BYTES32_SCHEMA),
                namedSchema(TRANSACTIONS, schemaRegistry.get(TRANSACTIONS_SCHEMA)),
                namedSchema(
                    WITHDRAWALS,
                    SszListSchema.create(
                        Withdrawal.SSZ_SCHEMA, specConfig.getMaxWithdrawalsPerPayload())),
                namedSchema(BLOB_GAS_USED, SszPrimitiveSchemas.UINT64_SCHEMA),
                namedSchema(EXCESS_BLOB_GAS, SszPrimitiveSchemas.UINT64_SCHEMA)));
    final int bluuHaVersion = specConfig.getBluuHaVersion();
    if (bluuHaVersion != 0) {
      fields.add(namedSchema("bluu_approval_root", SszPrimitiveSchemas.BYTES32_SCHEMA));
      final SszListSchema<?, ?> bundleSchema =
          bluuHaVersion == 2
              ? SszListSchema.create(BluuHa.V2_RECORD_SCHEMA, BluuApprovalCertificate.MAX_RECORDS)
              : SszListSchema.create(BluuHa.PROOF_SCHEMA, specConfig.getMaxTransactionsPerPayload());
      fields.add(namedSchema("bluu_approval_bundle", bundleSchema));
    }
    return fields;
  }

  @SuppressWarnings("unchecked")
  public SszListSchema<SszByteVector, ?> getBluuBundleSchema() {
    return (SszListSchema<SszByteVector, ?>) getChildSchema(getFieldIndex("bluu_approval_bundle"));
  }

  @SuppressWarnings("unchecked")
  SszListSchema<SszByteList, ?> getBluuV2BundleSchema() {
    return (SszListSchema<SszByteList, ?>) getChildSchema(getFieldIndex("bluu_approval_bundle"));
  }

  public int getBluuHaVersion() {
    return bluuHaVersion;
  }

  public boolean isBluuHaBootstrap() {
    return bluuHaBootstrap;
  }

  public boolean isBluuHaEnabled() {
    return bluuHaVersion != 0;
  }

  public ExecutionPayloadSchemaDeneb(
      final SpecConfigDeneb specConfig, final SchemaRegistry schemaRegistry) {
    super("ExecutionPayloadDeneb", fields(specConfig, schemaRegistry));
    this.bluuHaVersion = specConfig.getBluuHaVersion();
    this.bluuHaBootstrap = specConfig.isBluuHaBootstrap();
    this.transactionSchema = schemaRegistry.get(TRANSACTION_SCHEMA);
    this.defaultExecutionPayload = createFromBackingNode(getDefaultTree());
  }

  @Override
  public ExecutionPayloadDenebImpl getDefault() {
    return defaultExecutionPayload;
  }

  @Override
  public SszByteListSchema<Transaction> getTransactionSchema() {
    return transactionSchema;
  }

  @Override
  public SszListSchema<Withdrawal, ? extends SszList<Withdrawal>> getWithdrawalsSchemaRequired() {
    return getWithdrawalsSchema();
  }

  @Override
  public WithdrawalSchema getWithdrawalSchemaRequired() {
    return getWithdrawalSchema();
  }

  public WithdrawalSchema getWithdrawalSchema() {
    return (WithdrawalSchema) getWithdrawalsSchema().getElementSchema();
  }

  @Override
  public LongList getBlindedNodeGeneralizedIndices() {
    if (isBluuHaEnabled()) {
      return LongList.of(
          getChildGeneralizedIndex(getFieldIndex(TRANSACTIONS)),
          getChildGeneralizedIndex(getFieldIndex(WITHDRAWALS)),
          getChildGeneralizedIndex(getFieldIndex("bluu_approval_bundle")));
    }
    return LongList.of(
        getChildGeneralizedIndex(getFieldIndex(TRANSACTIONS)),
        getChildGeneralizedIndex(getFieldIndex(WITHDRAWALS)));
  }

  @Override
  public ExecutionPayload createExecutionPayload(
      final Consumer<ExecutionPayloadBuilder> builderConsumer) {
    final ExecutionPayloadBuilderDeneb builder = new ExecutionPayloadBuilderDeneb().schema(this);
    builderConsumer.accept(builder);
    return builder.build();
  }

  @Override
  public ExecutionPayloadDenebImpl createFromBackingNode(final TreeNode node) {
    return new ExecutionPayloadDenebImpl(this, node);
  }

  public SszByteListSchema<?> getExtraDataSchema() {
    return (SszByteListSchema<?>) getChildSchema(getFieldIndex(EXTRA_DATA));
  }

  @SuppressWarnings("unchecked")
  public SszListSchema<Transaction, ?> getTransactionsSchema() {
    return (SszListSchema<Transaction, ?>) getChildSchema(getFieldIndex(TRANSACTIONS));
  }

  @SuppressWarnings("unchecked")
  public SszListSchema<Withdrawal, ?> getWithdrawalsSchema() {
    return (SszListSchema<Withdrawal, ?>) getChildSchema(getFieldIndex(WITHDRAWALS));
  }

  @Override
  public ExecutionPayloadSchemaDeneb toVersionDenebRequired() {
    return this;
  }
}
