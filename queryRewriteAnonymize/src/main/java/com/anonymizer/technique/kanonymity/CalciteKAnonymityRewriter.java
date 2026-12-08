package com.anonymizer.technique.kanonymity;

import com.anonymizer.middleware.calcite.CalciteQueryMiddleware;
import com.anonymizer.middleware.calcite.CalciteRewriteContext;
import com.anonymizer.model.RewrittenQuery;
import com.anonymizer.spi.QueryMiddleware;
import com.anonymizer.spi.TechniqueRewriter;

import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.core.JoinRelType;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.rel.type.RelDataTypeField;
import org.apache.calcite.rex.RexBuilder;
import org.apache.calcite.rex.RexNode;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.fun.SqlStdOperatorTable;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.RelBuilder;
import org.apache.calcite.util.ImmutableBitSet;

import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Apache Calcite {@link TechniqueRewriter} for {@link KAnonymitySpec}.
 *
 * <p>Converts arbitrary SELECT queries into a {@link RelNode} tree, applies
 * quasi-identifier generalization projections ({@code CASE} for
 * {@code RANGE_BUCKETS}, {@code SUBSTRING+CONCAT} for {@code PREFIX_MASK},
 * constant literal for {@code SUPPRESS}), computes equivalence-class counts
 * with {@code eq_count >= k}, and joins back to the generalized row stream.</p>
 */
public class CalciteKAnonymityRewriter implements TechniqueRewriter<KAnonymitySpec> {

    @Override
    public String techniqueId() {
        return KAnonymityTechnique.ID;
    }

    @Override
    public String middlewareId() {
        return CalciteQueryMiddleware.ID;
    }

    @Override
    public Class<KAnonymitySpec> specType() {
        return KAnonymitySpec.class;
    }

    @Override
    public RewrittenQuery rewrite(String originalSql, KAnonymitySpec spec, QueryMiddleware middleware) {
        Objects.requireNonNull(originalSql, "originalSql");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(middleware, "middleware");

        CalciteRewriteContext ctx = middleware.capability(CalciteRewriteContext.class)
                .orElseThrow(() -> new IllegalStateException(
                        "Middleware '" + middleware.id() + "' does not provide CalciteRewriteContext"));

        String anonymizedSql = doRewrite(originalSql, spec, ctx, true);
        return new RewrittenQuery(anonymizedSql);
    }

    @Override
    public Optional<String> rewriteForAnalysis(
            String originalSql, KAnonymitySpec spec, QueryMiddleware middleware) {
        Objects.requireNonNull(originalSql, "originalSql");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(middleware, "middleware");

        CalciteRewriteContext ctx = middleware.capability(CalciteRewriteContext.class)
                .orElseThrow(() -> new IllegalStateException(
                        "Middleware '" + middleware.id() + "' does not provide CalciteRewriteContext"));

        return Optional.of(doRewrite(originalSql, spec, ctx, false));
    }

    private String doRewrite(
            String originalSql,
            KAnonymitySpec spec,
            CalciteRewriteContext ctx,
            boolean applyKFilter) {

        SqlNode parsed = ctx.parseQuery(originalSql);
        RelNode originalRel = ctx.sqlToRelNode(parsed);
        RelDataType inputRowType = originalRel.getRowType();

        for (QiRule rule : spec.qiRules()) {
            if (findFieldIndex(inputRowType, rule.columnName()) < 0) {
                throw new IllegalArgumentException("Column '" + rule.columnName()
                        + "' not found in query output. Available columns: "
                        + inputRowType.getFieldNames()
                        + ". QI rules must refer to columns present in the query output, "
                        + "even if they exist in the underlying table.");
            }
        }

        // Branch Q: equivalence classes with COUNT(*)
        RelBuilder qBuilder = ctx.newRelBuilder();
        qBuilder.push(ctx.sqlToRelNode(parsed));

        RelDataTypeFactory typeFactory = qBuilder.getTypeFactory();
        RexBuilder rexBuilder = qBuilder.getRexBuilder();

        List<RexNode> qProjections = new ArrayList<>();
        List<String> qNames = new ArrayList<>();

        for (QiRule rule : spec.qiRules()) {
            int fieldIndex = findFieldIndex(inputRowType, rule.columnName());
            RexNode generalized = buildGeneralizationExpr(
                    qBuilder, rexBuilder, typeFactory, fieldIndex, rule);
            qProjections.add(generalized);
            qNames.add(rule.columnName() + "_EQ_KEY");
        }

        qBuilder.project(qProjections, qNames);

        int qiCount = qProjections.size();
        qBuilder.aggregate(
                qBuilder.groupKey(ImmutableBitSet.of(
                        IntStream.range(0, qiCount).boxed().collect(Collectors.toList()))),
                qBuilder.count(false, "eq_count"));

        if (!applyKFilter) {
            return ctx.relToSql(qBuilder.build());
        }

        qBuilder.filter(
                qBuilder.call(
                        SqlStdOperatorTable.GREATER_THAN_OR_EQUAL,
                        qBuilder.field(qiCount),
                        qBuilder.literal(spec.k())));
        RelNode qRel = qBuilder.build();

        // Branch T: row-level stream with generalized QI expressions
        RelBuilder tBuilder = ctx.newRelBuilder();
        tBuilder.push(ctx.sqlToRelNode(parsed));

        List<RexNode> tProjections = new ArrayList<>();
        List<String> tNames = new ArrayList<>();
        Map<String, Integer> qiColIndexInT = new LinkedHashMap<>();

        for (int i = 0; i < inputRowType.getFieldCount(); i++) {
            RelDataTypeField field = inputRowType.getFieldList().get(i);
            String colName = field.getName();
            QiRule matchingRule = findMatchingQiRule(spec, colName);
            if (matchingRule != null) {
                RexNode genExpr = buildGeneralizationExpr(
                        tBuilder, rexBuilder, typeFactory, i, matchingRule);
                tProjections.add(genExpr);
                tNames.add(colName);
                qiColIndexInT.put(matchingRule.columnName().toUpperCase(Locale.ROOT), i);
            } else {
                tProjections.add(tBuilder.field(i));
                tNames.add(colName);
            }
        }
        tBuilder.project(tProjections, tNames);
        RelNode tRel = tBuilder.build();

        // Join T with Q on generalized equivalence keys
        RelBuilder joinBuilder = ctx.newRelBuilder();
        joinBuilder.push(tRel);
        joinBuilder.push(qRel);

        List<RexNode> joinConditions = new ArrayList<>();
        for (int j = 0; j < spec.qiRules().size(); j++) {
            QiRule rule = spec.qiRules().get(j);
            int tIdx = qiColIndexInT.get(rule.columnName().toUpperCase(Locale.ROOT));
            RexNode leftField = joinBuilder.field(2, 0, tIdx);
            RexNode rightField = joinBuilder.field(2, 1, j);
            joinConditions.add(joinBuilder.call(SqlStdOperatorTable.EQUALS, leftField, rightField));
        }

        joinBuilder.join(JoinRelType.INNER, joinConditions);

        int tColCount = tRel.getRowType().getFieldCount();
        List<RexNode> finalCols = new ArrayList<>();
        for (int i = 0; i < tColCount; i++) {
            finalCols.add(joinBuilder.field(i));
        }
        joinBuilder.project(finalCols, tNames);

        return ctx.relToSql(joinBuilder.build());
    }

    private QiRule findMatchingQiRule(KAnonymitySpec spec, String colName) {
        for (QiRule rule : spec.qiRules()) {
            if (rule.columnName().equalsIgnoreCase(colName)) {
                return rule;
            }
        }
        return null;
    }

    private RexNode buildGeneralizationExpr(
            RelBuilder builder,
            RexBuilder rexBuilder,
            RelDataTypeFactory typeFactory,
            int fieldIndex,
            QiRule rule) {

        RexNode fieldRef = builder.field(fieldIndex);
        RelDataType varcharType = typeFactory.createSqlType(SqlTypeName.VARCHAR, 256);

        return switch (rule.strategy()) {
            case RANGE_BUCKETS -> {
                List<Double> bounds = rule.bounds();
                List<String> labels = rule.labels();

                List<RexNode> caseOperands = new ArrayList<>();
                for (int i = 0; i < bounds.size(); i++) {
                    RexNode condition = rexBuilder.makeCall(
                            SqlStdOperatorTable.LESS_THAN,
                            fieldRef,
                            rexBuilder.makeExactLiteral(BigDecimal.valueOf(bounds.get(i))));
                    RexNode thenExpr = rexBuilder.makeCast(
                            varcharType,
                            rexBuilder.makeLiteral(labels.get(i)));
                    caseOperands.add(condition);
                    caseOperands.add(thenExpr);
                }

                RexNode elseExpr = rexBuilder.makeCast(
                        varcharType,
                        rexBuilder.makeLiteral(labels.get(labels.size() - 1)));
                caseOperands.add(elseExpr);

                yield rexBuilder.makeCall(SqlStdOperatorTable.CASE, caseOperands);
            }

            case PREFIX_MASK -> {
                if (rule.prefixLength() <= 0) {
                    yield rexBuilder.makeCast(varcharType, rexBuilder.makeLiteral(rule.maskSuffix()));
                }

                RexNode substring = rexBuilder.makeCall(
                        SqlStdOperatorTable.SUBSTRING,
                        fieldRef,
                        rexBuilder.makeExactLiteral(BigDecimal.ONE),
                        rexBuilder.makeExactLiteral(BigDecimal.valueOf(rule.prefixLength())));

                RexNode concat = rexBuilder.makeCall(
                        SqlStdOperatorTable.CONCAT,
                        substring,
                        rexBuilder.makeLiteral(rule.maskSuffix()));

                yield rexBuilder.makeCast(varcharType, concat);
            }

            case SUPPRESS -> rexBuilder.makeCast(varcharType, rexBuilder.makeLiteral(rule.maskSuffix()));
        };
    }

    private int findFieldIndex(RelDataType rowType, String columnName) {
        List<RelDataTypeField> fields = rowType.getFieldList();
        for (int i = 0; i < fields.size(); i++) {
            if (fields.get(i).getName().equalsIgnoreCase(columnName)) {
                return i;
            }
        }
        return -1;
    }
}
