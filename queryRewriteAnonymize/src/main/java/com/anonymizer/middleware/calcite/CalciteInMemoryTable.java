package com.anonymizer.middleware.calcite;

import org.apache.calcite.DataContext;
import org.apache.calcite.linq4j.Enumerable;
import org.apache.calcite.linq4j.Linq4j;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.schema.ScannableTable;
import org.apache.calcite.schema.impl.AbstractTable;
import org.apache.calcite.sql.type.SqlTypeName;

import java.util.List;
import java.util.Objects;

/**
 * Calcite-compatible in-memory table backed by {@code Object[]} rows.
 */
public class CalciteInMemoryTable extends AbstractTable implements ScannableTable {

    private final List<String> columnNames;
    private final List<SqlTypeName> columnTypes;
    private final List<Object[]> rows;

    public CalciteInMemoryTable(
            List<String> columnNames,
            List<SqlTypeName> columnTypes,
            List<Object[]> rows) {
        this.columnNames = List.copyOf(Objects.requireNonNull(columnNames, "columnNames"));
        this.columnTypes = List.copyOf(Objects.requireNonNull(columnTypes, "columnTypes"));
        this.rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        if (this.columnNames.size() != this.columnTypes.size()) {
            throw new IllegalArgumentException(
                    "columnNames size (" + this.columnNames.size()
                            + ") must match columnTypes size (" + this.columnTypes.size() + ")");
        }
    }

    @Override
    public RelDataType getRowType(RelDataTypeFactory typeFactory) {
        RelDataTypeFactory.Builder builder = typeFactory.builder();
        for (int i = 0; i < columnNames.size(); i++) {
            builder.add(columnNames.get(i), columnTypes.get(i));
        }
        return builder.build();
    }

    @Override
    public Enumerable<Object[]> scan(DataContext root) {
        return Linq4j.asEnumerable(rows);
    }

    public List<String> getColumnNames() { return columnNames; }
    public List<SqlTypeName> getColumnTypes() { return columnTypes; }
    public List<Object[]> getRows() { return rows; }
}
