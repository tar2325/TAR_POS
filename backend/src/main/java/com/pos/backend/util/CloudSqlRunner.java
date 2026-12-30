package com.pos.backend.util;

import org.flywaydb.core.Flyway;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Standalone CLI utility to apply TAR_POS Flyway migrations (V1-V6) and import
 * a converted PostgreSQL SQL file directly into Cloud PostgreSQL (Render / Neon / Supabase)
 * without requiring local `psql` installation.
 */
public final class CloudSqlRunner {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: CloudSqlRunner <DATABASE_URL> <POSTGRES_SQL_FILE>");
            System.exit(1);
        }

        String rawUrl = args[0].trim();
        Path sqlPath = Path.of(args[1]);
        if (!Files.exists(sqlPath)) {
            System.err.println("SQL file not found: " + sqlPath);
            System.exit(1);
        }

        ParsedConn connInfo = parseUrl(rawUrl);
        System.out.println("Connecting to PostgreSQL: " + connInfo.jdbcUrl());

        // 1. Ensure TAR_POS schema (V1-V6) exists via Flyway
        Flyway flyway = Flyway.configure()
                .dataSource(connInfo.jdbcUrl(), connInfo.username(), connInfo.password())
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .load();
        flyway.migrate();
        System.out.println("Flyway schema migrations verified.");

        // 2. Execute converted PostgreSQL statements in a single transaction
        String sql = Files.readString(sqlPath, StandardCharsets.UTF_8);
        List<String> statements = splitStatements(sql);
        System.out.println("Executing " + statements.size() + " SQL statements...");

        try (Connection conn = DriverManager.getConnection(connInfo.jdbcUrl(), connInfo.username(), connInfo.password())) {
            conn.setAutoCommit(false);
            try (Statement st = conn.createStatement()) {
                for (String stmt : statements) {
                    String trimmed = stmt.trim();
                    if (trimmed.isEmpty()
                            || trimmed.equalsIgnoreCase("BEGIN")
                            || trimmed.equalsIgnoreCase("COMMIT")) {
                        continue;
                    }
                    st.execute(trimmed);
                }
                conn.commit();
                System.out.println("Transaction committed successfully!");
            } catch (Exception e) {
                conn.rollback();
                throw e;
            }

            System.out.println("\n=== Cloud PostgreSQL Row Counts ===");
            String[] tables = {"categories", "products", "product_barcodes", "app_users", "cashier_shifts", "sale_orders", "sale_items", "stock_movements"};
            try (Statement st = conn.createStatement()) {
                for (String t : tables) {
                    try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + t)) {
                        if (rs.next()) {
                            System.out.printf("  %-18s : %d%n", t, rs.getLong(1));
                        }
                    }
                }
            }
        }
    }

    private record ParsedConn(String jdbcUrl, String username, String password) {}

    private static ParsedConn parseUrl(String raw) throws Exception {
        String user = System.getenv("CLOUD_DB_USER") != null ? System.getenv("CLOUD_DB_USER") : "";
        String pass = System.getenv("CLOUD_DB_PASSWORD") != null ? System.getenv("CLOUD_DB_PASSWORD") : "";

        if (raw.startsWith("postgres://") || raw.startsWith("postgresql://")) {
            URI uri = new URI(raw.replaceFirst("^postgres(ql)?://", "http://"));
            String host = uri.getHost();
            int port = uri.getPort() == -1 ? 5432 : uri.getPort();
            String path = uri.getPath();
            String query = uri.getQuery();

            String jdbc = "jdbc:postgresql://" + host + ":" + port + path;
            if (query != null && !query.isBlank()) {
                // Convert libpq snake_case channel_binding to pgjdbc camelCase or strip if unsupported
                String cleaned = query.replaceAll("(^|&)channel_binding=[^&]*", "")
                        .replaceAll("^&|&$", "")
                        .replace("&&", "&");
                if (!cleaned.isBlank()) {
                    jdbc += "?" + cleaned;
                } else if (!"localhost".equalsIgnoreCase(host) && !"127.0.0.1".equals(host)) {
                    jdbc += "?sslmode=require";
                }
            } else if (!"localhost".equalsIgnoreCase(host) && !"127.0.0.1".equals(host)) {
                jdbc += "?sslmode=require";
            }

            String userInfo = uri.getRawUserInfo();
            if (userInfo != null && userInfo.contains(":")) {
                String[] parts = userInfo.split(":", 2);
                user = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                pass = URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
            }
            return new ParsedConn(jdbc, user, pass);
        }

        return new ParsedConn(raw, user, pass);
    }

    private static List<String> splitStatements(String sql) {
        List<String> list = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuote = false;
        boolean inLineComment = false;

        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = (i + 1 < sql.length()) ? sql.charAt(i + 1) : '\0';

            if (inLineComment) {
                if (c == '\n') inLineComment = false;
                continue;
            }
            if (!inQuote && c == '-' && next == '-') {
                inLineComment = true;
                i++;
                continue;
            }
            if (c == '\'') {
                cur.append(c);
                if (inQuote && next == '\'') {
                    cur.append(next);
                    i++;
                } else {
                    inQuote = !inQuote;
                }
                continue;
            }
            if (!inQuote && c == ';') {
                String s = cur.toString().trim();
                if (!s.isEmpty()) list.add(s);
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        String last = cur.toString().trim();
        if (!last.isEmpty()) list.add(last);
        return list;
    }
}
