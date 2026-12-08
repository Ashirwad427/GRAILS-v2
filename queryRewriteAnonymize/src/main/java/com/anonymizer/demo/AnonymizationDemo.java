package com.anonymizer.demo;

import com.anonymizer.cache.InMemorySpecCache;
import com.anonymizer.executor.AnonymizationExecutor;
import com.anonymizer.middleware.calcite.CalciteQueryMiddleware;
import com.anonymizer.model.AnonymizationExecutionResult;
import com.anonymizer.spi.QueryMiddleware;
import com.anonymizer.spi.TechniqueEvaluation;
import com.anonymizer.technique.kanonymity.*;
import org.apache.calcite.sql.type.SqlTypeName;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Demo showcase for the extensible Query Rewrite Anonymization Engine,
 * running k-anonymity over Apache Calcite middleware.
 *
 * Run with: {@code mvn exec:java -Dexec.mainClass=com.anonymizer.demo.AnonymizationDemo}
 */
public class AnonymizationDemo {

    private static final String RESET  = "\u001B[0m";
    private static final String BOLD   = "\u001B[1m";
    private static final String CYAN   = "\u001B[36m";
    private static final String GREEN  = "\u001B[32m";
    private static final String YELLOW = "\u001B[33m";
    private static final String RED    = "\u001B[31m";
    private static final String BLUE   = "\u001B[34m";
    private static final String DIM    = "\u001B[2m";

    private static final List<String> PATIENT_COLS = List.of("ID", "NAME", "AGE", "ZIP", "DISEASE");
    private static final List<SqlTypeName> PATIENT_TYPES = List.of(
            SqlTypeName.INTEGER, SqlTypeName.VARCHAR, SqlTypeName.INTEGER,
            SqlTypeName.VARCHAR, SqlTypeName.VARCHAR);

    private static final List<Object[]> PATIENT_ROWS = List.of(
            new Object[]{1,  "Alice",   22, "10001", "Flu"},
            new Object[]{2,  "Bob",     25, "10002", "Diabetes"},
            new Object[]{3,  "Carol",   27, "10003", "Asthma"},
            new Object[]{4,  "Dan",     29, "10004", "Flu"},
            new Object[]{5,  "Eve",     34, "20001", "Hypertension"},
            new Object[]{6,  "Frank",   40, "20002", "Diabetes"},
            new Object[]{7,  "Grace",   46, "30001", "Asthma"},
            new Object[]{8,  "Heidi",   48, "30002", "Cancer"},
            new Object[]{9,  "Ivan",    50, "30003", "Flu"},
            new Object[]{10, "Judy",    52, "30004", "Diabetes"},
            new Object[]{11, "Kevin",   58, "30005", "Hypertension"},
            new Object[]{12, "Laura",   62, "40001", "Flu"},
            new Object[]{13, "Mallory", 68, "40002", "Cancer"},
            new Object[]{14, "Niaj",    72, "40003", "Diabetes"},
            new Object[]{15, "Oscar",   78, "40004", "Asthma"}
    );

    private static final List<String> VISIT_COLS = List.of("VISIT_ID", "PATIENT_ID", "DEPARTMENT", "VISIT_YEAR");
    private static final List<SqlTypeName> VISIT_TYPES = List.of(
            SqlTypeName.INTEGER, SqlTypeName.INTEGER, SqlTypeName.VARCHAR, SqlTypeName.INTEGER);

    private static final List<Object[]> VISIT_ROWS = List.of(
            new Object[]{101,  1, "Cardiology",   2022},
            new Object[]{102,  2, "Neurology",    2023},
            new Object[]{103,  3, "Cardiology",   2023},
            new Object[]{104,  5, "Orthopedics",  2022},
            new Object[]{105,  7, "Cardiology",   2024},
            new Object[]{106,  8, "Neurology",    2024},
            new Object[]{107,  9, "Cardiology",   2022},
            new Object[]{108, 10, "Orthopedics",  2023},
            new Object[]{109, 12, "Cardiology",   2024},
            new Object[]{110, 13, "Neurology",    2023},
            new Object[]{111, 14, "Cardiology",   2022},
            new Object[]{112, 15, "Neurology",    2024}
    );

    public static void main(String[] args) throws Exception {
        printBanner();

        try (CalciteQueryMiddleware middleware = CalciteQueryMiddleware.builder()
                .addTable("PATIENTS", PATIENT_COLS, PATIENT_TYPES, PATIENT_ROWS)
                .addTable("VISITS", VISIT_COLS, VISIT_TYPES, VISIT_ROWS)
                .schemaVersion("v1")
                .build()) {

            AnonymizationExecutor executor = AnonymizationExecutor.builder()
                    .middleware(middleware)
                    .registerTechnique(new KAnonymityTechnique(new DeterministicCoarseningAgent()))
                    .registerRewriter(new CalciteKAnonymityRewriter())
                    .specCache(new InMemorySpecCache())
                    .maxRefinementSteps(3)
                    .maxLoopDurationMs(10_000L)
                    .enableShapeCache(true)
                    .build();

            printRawData(middleware);

            runScenario(1,
                    "Explicit column SELECT  —  Baseline already satisfies budget (no agent needed)",
                    "SELECT \"NAME\", \"AGE\", \"ZIP\" FROM \"PATIENTS\"",
                    new KAnonymitySpec.Builder()
                            .k(3)
                            .maxSuppressionRatio(0.20)
                            .addQiRule(new QiRule.Builder()
                                    .columnName("AGE")
                                    .strategy(QiStrategy.RANGE_BUCKETS)
                                    .bounds(List.of(30.0, 45.0, 60.0))
                                    .labels(List.of("<30", "30-45", "45-60", "60+"))
                                    .build())
                            .build(),
                    middleware, executor);

            runScenario(2,
                    "Tight bounds on SELECT *  —  Agent invoked to coarsen spec (13.3% > 10% budget)",
                    "SELECT * FROM \"PATIENTS\"",
                    new KAnonymitySpec.Builder()
                            .k(3)
                            .maxSuppressionRatio(0.10)
                            .addQiRule(new QiRule.Builder()
                                    .columnName("AGE")
                                    .strategy(QiStrategy.RANGE_BUCKETS)
                                    .bounds(List.of(30.0, 45.0, 60.0))
                                    .labels(List.of("<30", "30-45", "45-60", "60+"))
                                    .build())
                            .build(),
                    middleware, executor);

            runScenario(2,
                    "Repeated query from Scenario 2  —  Cache HIT! Agent skipped automatically",
                    "SELECT * FROM \"PATIENTS\"",
                    new KAnonymitySpec.Builder()
                            .k(3)
                            .maxSuppressionRatio(0.10)
                            .addQiRule(new QiRule.Builder()
                                    .columnName("AGE")
                                    .strategy(QiStrategy.RANGE_BUCKETS)
                                    .bounds(List.of(30.0, 45.0, 60.0))
                                    .labels(List.of("<30", "30-45", "45-60", "60+"))
                                    .build())
                            .build(),
                    middleware, executor);

            runScenario(3,
                    "Dynamic JOIN query  —  k-anonymity over PATIENTS ⨝ VISITS, PREFIX_MASK on ZIP",
                    "SELECT p.\"AGE\", p.\"ZIP\", v.\"DEPARTMENT\" "
                            + "FROM \"PATIENTS\" p "
                            + "INNER JOIN \"VISITS\" v ON p.\"ID\" = v.\"PATIENT_ID\"",
                    new KAnonymitySpec.Builder()
                            .k(2)
                            .maxSuppressionRatio(0.30)
                            .addQiRule(new QiRule.Builder()
                                    .columnName("AGE")
                                    .strategy(QiStrategy.RANGE_BUCKETS)
                                    .bounds(List.of(45.0))
                                    .labels(List.of("<45", "45+"))
                                    .build())
                            .addQiRule(new QiRule.Builder()
                                    .columnName("ZIP")
                                    .strategy(QiStrategy.PREFIX_MASK)
                                    .prefixLength(1)
                                    .minPrefixLength(1)
                                    .maskSuffix("****")
                                    .build())
                            .build(),
                    middleware, executor);

            printLine();
            System.out.println(BOLD + GREEN + "  Demo complete — all scenarios finished." + RESET);
            printLine();
        }
    }

    private static void runScenario(
            int num,
            String title,
            String originalSql,
            KAnonymitySpec spec,
            QueryMiddleware middleware,
            AnonymizationExecutor executor) {

        printLine();
        System.out.println(BOLD + CYAN + "  SCENARIO " + num + ":  " + title + RESET);
        printLine();

        System.out.println(BOLD + YELLOW + "\n  Policy / KAnonymitySpec" + RESET);
        System.out.println(DIM + "  ┌─────────────────────────────────────────────────────────────────────" + RESET);
        System.out.printf("  │  technique = %s, middleware = %s%n", spec.techniqueId(), middleware.id());
        System.out.printf("  │  k = %d%n", spec.k());
        System.out.printf("  │  maxSuppressionRatio = %.0f%%%n", spec.maxSuppressionRatio() * 100);
        for (QiRule r : spec.qiRules()) {
            switch (r.strategy()) {
                case RANGE_BUCKETS -> System.out.printf(
                        "  │  QI  %-12s  RANGE_BUCKETS  bounds=%s  labels=%s%n",
                        r.columnName(), r.bounds(), r.labels());
                case PREFIX_MASK -> System.out.printf(
                        "  │  QI  %-12s  PREFIX_MASK    prefixLength=%d  mask=\"%s\"%n",
                        r.columnName(), r.prefixLength(), r.maskSuffix());
                case SUPPRESS -> System.out.printf(
                        "  │  QI  %-12s  SUPPRESS       mask=\"%s\"%n",
                        r.columnName(), r.maskSuffix());
            }
        }
        System.out.println(DIM + "  └─────────────────────────────────────────────────────────────────────" + RESET);

        System.out.println(BOLD + YELLOW + "\n  Incoming SQL Query" + RESET);
        printSqlBox(originalSql);

        System.out.println(BOLD + YELLOW + "\n  Original Data (before anonymisation)" + RESET);
        printTable(middleware.executeQuery(originalSql));

        long t0 = System.currentTimeMillis();
        AnonymizationExecutionResult<KAnonymitySpec, TechniqueEvaluation> result =
                executor.execute(originalSql, spec);
        long elapsed = System.currentTimeMillis() - t0;

        System.out.println(BOLD + YELLOW + "\n  Rewritten SQL (k-Anonymity enforced)" + RESET);
        printSqlBox(result.rewrittenSql());

        System.out.println(BOLD + YELLOW + "\n  Anonymised Output" + RESET);
        printTable(result.resultRows());

        KAnonymityEvaluation initialEval = result.initialEvaluationAs(KAnonymityEvaluation.class);
        KAnonymityEvaluation finalEval = result.finalEvaluationAs(KAnonymityEvaluation.class);

        System.out.println(BOLD + YELLOW + "\n  Execution Summary" + RESET);
        System.out.println(DIM + "  ┌─────────────────────────────────────────────────────────────────────" + RESET);
        printMetric("Total elapsed", elapsed + " ms");
        printMetric("Cache hit", result.cacheHit() ? GREEN + "yes" + RESET : "no");
        printMetric("Agent invoked", result.agentInvoked() ? YELLOW + "yes" + RESET : GREEN + "no" + RESET);
        printMetric("Refinement steps", String.valueOf(result.stepsExecuted()));
        printMetric("Capped at max steps", result.cappedAtMaxSteps() ? RED + "yes" + RESET : GREEN + "no" + RESET);
        printMetric("Budget exceeded flag", result.budgetExceeded() ? RED + "yes" + RESET : GREEN + "no" + RESET);
        printMetric("Initial suppression", pct(initialEval.suppressionRatio()));
        printMetric("Final suppression", colorPct(
                finalEval.suppressionRatio(),
                result.finalSpec().maxSuppressionRatio()));
        printMetric("Max suppression budget", pct(result.finalSpec().maxSuppressionRatio()));

        if (result.agentInvoked()) {
            System.out.println(DIM + "  │" + RESET);
            System.out.println(DIM + "  │  Winning (coarsened) spec bounds:" + RESET);
            for (QiRule r : result.finalSpec().qiRules()) {
                if (r.strategy() == QiStrategy.RANGE_BUCKETS) {
                    System.out.printf(DIM + "  │    %-12s → bounds=%s%n" + RESET, r.columnName(), r.bounds());
                }
            }
        }
        System.out.println(DIM + "  └─────────────────────────────────────────────────────────────────────" + RESET);
        System.out.println();
    }

    private static void printBanner() {
        System.out.println();
        System.out.println(BOLD + CYAN
                + "╔══════════════════════════════════════════════════════════════════════╗");
        System.out.println(
                "║      Query Rewrite Anonymization Engine  —  Demo Showcase            ║");
        System.out.println(
                "╚══════════════════════════════════════════════════════════════════════╝" + RESET);
    }

    private static void printLine() {
        System.out.println(DIM
                + "──────────────────────────────────────────────────────────────────────────" + RESET);
    }

    private static void printSqlBox(String sql) {
        String indented = sql.trim().replace("\n", "\n  │  ");
        System.out.println(DIM + "  ┌─────────────────────────────────────────────────────────────────────" + RESET);
        System.out.println("  │  " + BLUE + BOLD + indented + RESET);
        System.out.println(DIM + "  └─────────────────────────────────────────────────────────────────────" + RESET);
    }

    private static void printRawData(QueryMiddleware middleware) {
        printLine();
        System.out.println(BOLD + CYAN + "  RAW TABLES IN MEMORY" + RESET);
        printLine();

        System.out.println(BOLD + YELLOW + "\n  PATIENTS table (15 rows)" + RESET);
        printTable(middleware.executeQuery("SELECT * FROM \"PATIENTS\""));

        System.out.println(BOLD + YELLOW + "\n  VISITS table (12 rows)" + RESET);
        printTable(middleware.executeQuery("SELECT * FROM \"VISITS\""));
    }

    private static void printTable(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) {
            System.out.println("  " + DIM + "(empty result)" + RESET);
            return;
        }

        List<String> cols = new ArrayList<>(rows.get(0).keySet());
        Map<String, Integer> widths = new LinkedHashMap<>();
        for (String c : cols) widths.put(c, c.length());
        for (Map<String, Object> row : rows) {
            for (String c : cols) {
                String v = String.valueOf(row.get(c));
                widths.put(c, Math.max(widths.get(c), v.length()));
            }
        }

        StringBuilder sep = new StringBuilder("  +");
        StringBuilder hdr = new StringBuilder("  |");
        for (String c : cols) {
            int w = widths.get(c) + 2;
            sep.append("-".repeat(w)).append("+");
            hdr.append(" ").append(BOLD).append(String.format("%-" + widths.get(c) + "s", c)).append(RESET).append(" |");
        }
        System.out.println(DIM + sep + RESET);
        System.out.println(hdr);
        System.out.println(DIM + sep + RESET);

        for (Map<String, Object> row : rows) {
            StringBuilder line = new StringBuilder("  |");
            for (String c : cols) {
                String v = String.valueOf(row.get(c));
                line.append(" ").append(String.format("%-" + widths.get(c) + "s", v)).append(" |");
            }
            System.out.println(line);
        }
        System.out.println(DIM + sep + RESET);
        System.out.printf("  %s%d row(s)%s%n%n", DIM, rows.size(), RESET);
    }

    private static void printMetric(String label, String value) {
        System.out.printf("  │  %-28s %s%n", label + ":", value);
    }

    private static String pct(double ratio) {
        return String.format("%.1f%%", ratio * 100);
    }

    private static String colorPct(double ratio, double budget) {
        String s = pct(ratio);
        return ratio <= budget ? GREEN + s + RESET : RED + s + RESET;
    }
}
