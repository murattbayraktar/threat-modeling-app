package com.bank.tm.core.store;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Saf JDBC yardımcıları (parametre bağlama, sorgu, şema betiği). JdbcReviewStore'daki özel yardımcıların
 * aynısıdır; yeni depolar bunu kullanır. JdbcReviewStore'un buna geçirilmesi ayrı, davranış değiştirmeyen bir
 * düzenleme olarak yapılabilir.
 */
final class JdbcSupport {

    @FunctionalInterface
    interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private final DataSource ds;

    JdbcSupport(DataSource ds) {
        this.ds = ds;
    }

    int update(String sql, Object... params) {
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            return ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("SQL hatası: " + e.getMessage(), e);
        }
    }

    <T> List<T> list(String sql, RowMapper<T> mapper, Object... params) {
        try (Connection c = ds.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                List<T> out = new ArrayList<>();
                while (rs.next()) out.add(mapper.map(rs));
                return out;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("SQL hatası: " + e.getMessage(), e);
        }
    }

    <T> Optional<T> one(String sql, RowMapper<T> mapper, Object... params) {
        List<T> l = list(sql, mapper, params);
        return l.isEmpty() ? Optional.empty() : Optional.of(l.get(0));
    }

    /** table yoksa classpath'teki betiği tek işlemde çalıştırır (satır yorumları atlanır, ';' ile ayrılır). */
    void runScriptIfMissing(String table, String resourcePath) {
        try (Connection c = ds.getConnection()) {
            if (tableExists(c, table)) return;
            String script;
            try (InputStream in = JdbcSupport.class.getClassLoader().getResourceAsStream(resourcePath)) {
                if (in == null) throw new IllegalStateException("Şema dosyası yok: " + resourcePath);
                script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try (Statement st = c.createStatement()) {
                String withoutComments = String.join("\n", script.lines()
                        .filter(l -> !l.strip().startsWith("--")).toList());
                for (String sql : withoutComments.split(";")) {
                    if (!sql.isBlank()) st.execute(sql.strip());
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(auto);
            }
        } catch (SQLException | IOException e) {
            throw new IllegalStateException("Veritabanı şeması oluşturulamadı: " + e.getMessage(), e);
        }
    }

    private static boolean tableExists(Connection c, String table) throws SQLException {
        for (String name : List.of(table, table.toUpperCase())) {
            try (ResultSet rs = c.getMetaData().getTables(null, null, name, new String[]{"TABLE"})) {
                if (rs.next()) return true;
            }
        }
        return false;
    }

    private static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            if (p == null) ps.setNull(i + 1, Types.VARCHAR);
            else if (p instanceof Integer v) ps.setInt(i + 1, v);
            else if (p instanceof Long v) ps.setLong(i + 1, v);
            else ps.setString(i + 1, p.toString());
        }
    }

    static String ts(Instant i) {
        return i == null ? null : i.toString();
    }

    static Instant inst(ResultSet rs, String col) throws SQLException {
        String v = rs.getString(col);
        return v == null ? null : Instant.parse(v);
    }
}
