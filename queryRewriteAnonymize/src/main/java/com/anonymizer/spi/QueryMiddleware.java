package com.anonymizer.spi;

import com.anonymizer.model.QueryAnalysis;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Abstraction over the underlying SQL/query middleware (for example, Apache
 * Calcite, DuckDB, Spark SQL, or a JDBC-backed engine).
 *
 * <p>Middlewares provide query introspection/analysis, execution, row-counting,
 * optional schema metadata, and optional engine-specific rewriting capabilities
 * accessed via {@link #capability(Class)}.</p>
 */
public interface QueryMiddleware {

    /**
     * Unique middleware identifier (e.g. {@code "calcite"}, {@code "duckdb"}).
     */
    String id();

    /**
     * Parses/validates the input query and extracts output columns, types,
     * referenced tables, and normalized shape hash.
     */
    QueryAnalysis analyze(String sql);

    /**
     * Executes a SQL query and returns result rows as ordered column maps.
     */
    List<Map<String, Object>> executeQuery(String sql);

    /**
     * Counts the total number of eligible rows produced by {@code sql}.
     */
    long countRows(String sql);

    /**
     * Optional built-in schema catalog exposed by this middleware.
     */
    default Optional<SchemaCatalog> schemaCatalog() {
        return Optional.empty();
    }

    /**
     * Exposes a middleware-specific capability (such as a Calcite rewrite
     * context) to compatible {@link TechniqueRewriter} implementations.
     */
    default <C> Optional<C> capability(Class<C> capabilityType) {
        return Optional.empty();
    }
}
