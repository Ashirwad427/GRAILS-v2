package com.anonymizer.spi;

import java.util.Map;
import java.util.Set;

/**
 * Provides schema metadata for query validation and spec verification.
 */
public interface SchemaCatalog {

    /**
     * Returns the set of column names for the given table.
     *
     * @param schemaName schema name
     * @param tableName  table name
     * @return set of column names
     */
    Set<String> getColumnNames(String schemaName, String tableName);

    /**
     * Returns the SQL type name for a column (e.g. "INTEGER", "VARCHAR").
     *
     * @param schemaName schema name
     * @param tableName  table name
     * @param columnName column name
     * @return SQL type name, or null if not found
     */
    String getColumnType(String schemaName, String tableName, String columnName);

    /**
     * Returns all columns and their types for a table.
     *
     * @param schemaName schema name
     * @param tableName  table name
     * @return map of column name to SQL type name
     */
    Map<String, String> getTableSchema(String schemaName, String tableName);

    /**
     * Returns the schema version identifier for cache invalidation.
     */
    String getSchemaVersion();
}
