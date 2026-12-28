package dev.diskanalyzer.core;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class H2HashStore implements HashStore {
    private static final int BATCH = 5000;

    private final Connection conn;
    private final PreparedStatement selectRoot;
    private final PreparedStatement insertRoot;
    private final PreparedStatement selectFile;
    private final PreparedStatement merge;
    private final Map<Path, Integer> rootIds = new HashMap<>();
    private int pending;
    private int queued;

    /** {@code dbFile} is the path without the {@code .mv.db} suffix. */
    public static H2HashStore open(Path dbFile) throws SQLException {
        return new H2HashStore("jdbc:h2:" + dbFile.toAbsolutePath());
    }

    public static H2HashStore inMemory() throws SQLException {
        return new H2HashStore("jdbc:h2:mem:" + UUID.randomUUID());
    }

    private H2HashStore(String url) throws SQLException {
        conn = DriverManager.getConnection(url);
        conn.setAutoCommit(false);
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE IF NOT EXISTS roots (id INT AUTO_INCREMENT PRIMARY KEY, "
                    + "path VARCHAR(4096) NOT NULL UNIQUE)");
            st.execute("CREATE TABLE IF NOT EXISTS files (root_id INT NOT NULL, rel_path VARCHAR(4096) NOT NULL, "
                    + "size BIGINT NOT NULL, mtime_ns BIGINT NOT NULL, sample_hash BINARY(16), full_hash BINARY(16), "
                    + "PRIMARY KEY (root_id, rel_path))");
        }
        conn.commit();
        selectRoot = conn.prepareStatement("SELECT id FROM roots WHERE path = ?");
        insertRoot = conn.prepareStatement("INSERT INTO roots (path) VALUES (?)", Statement.RETURN_GENERATED_KEYS);
        selectFile = conn.prepareStatement(
                "SELECT size, mtime_ns, sample_hash, full_hash FROM files WHERE root_id = ? AND rel_path = ?");
        merge = conn.prepareStatement("MERGE INTO files (root_id, rel_path, size, mtime_ns, sample_hash, full_hash) "
                + "KEY (root_id, rel_path) VALUES (?, ?, ?, ?, ?, ?)");
    }

    @Override
    public synchronized Hashes get(Path root, String rel, long size, long mtimeNs) {
        try {
            if (queued > 0) {
                merge.executeBatch();
                queued = 0;
            }
            selectFile.setInt(1, rootId(root));
            selectFile.setString(2, rel);
            try (ResultSet rs = selectFile.executeQuery()) {
                if (!rs.next() || rs.getLong(1) != size || rs.getLong(2) != mtimeNs) {
                    return null;
                }
                return new Hashes(rs.getBytes(3), rs.getBytes(4));
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized void put(Path root, String rel, long size, long mtimeNs, Hashes hashes) {
        try {
            merge.setInt(1, rootId(root));
            merge.setString(2, rel);
            merge.setLong(3, size);
            merge.setLong(4, mtimeNs);
            merge.setBytes(5, hashes.sample());
            merge.setBytes(6, hashes.full());
            merge.addBatch();
            queued++;
            if (++pending >= BATCH) {
                flushLocked();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized void flush() {
        try {
            flushLocked();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public synchronized void close() {
        try {
            if (!conn.isClosed()) {
                flushLocked();
                conn.close();
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private void flushLocked() throws SQLException {
        merge.executeBatch();
        conn.commit();
        pending = 0;
        queued = 0;
    }

    private int rootId(Path root) throws SQLException {
        Integer cached = rootIds.get(root);
        if (cached != null) {
            return cached;
        }
        selectRoot.setString(1, root.toString());
        try (ResultSet rs = selectRoot.executeQuery()) {
            if (rs.next()) {
                rootIds.put(root, rs.getInt(1));
                return rs.getInt(1);
            }
        }
        insertRoot.setString(1, root.toString());
        insertRoot.executeUpdate();
        try (ResultSet keys = insertRoot.getGeneratedKeys()) {
            keys.next();
            rootIds.put(root, keys.getInt(1));
            return keys.getInt(1);
        }
    }
}
