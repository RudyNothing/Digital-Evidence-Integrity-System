package com.evidence.database;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

public final class Database {
    private static final Path DATA_DIR = Path.of("data");
    private static final String DB_URL = "jdbc:sqlite:data/evidence.db";

    private Database() {}

    public static Connection getConnection() throws SQLException {
        Connection connection = DriverManager.getConnection(DB_URL);
        try (Statement s = connection.createStatement()) { s.execute("PRAGMA foreign_keys = ON"); }
        return connection;
    }

    private static void ensureColumn(Statement statement, String table, String column, String definition) throws SQLException {
        boolean found = false;
        try (var columns = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (columns.next()) if (column.equalsIgnoreCase(columns.getString("name"))) { found = true; break; }
        }
        if (!found) statement.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
    }

    public static void initialize() {
        try {
            Files.createDirectories(DATA_DIR);
            try (Connection connection = getConnection();
                 Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS users (
                        user_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        username TEXT NOT NULL UNIQUE,
                        password_hash TEXT NOT NULL,
                        role TEXT NOT NULL DEFAULT 'VIEWER',
                        account_status TEXT NOT NULL DEFAULT 'PENDING',
                        created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
                boolean hasAccountStatus = false;
                try (var columns = statement.executeQuery("PRAGMA table_info(users)")) {
                    while (columns.next()) {
                        if ("account_status".equalsIgnoreCase(columns.getString("name"))) {
                            hasAccountStatus = true;
                            break;
                        }
                    }
                }
                if (!hasAccountStatus) {
                    statement.execute("ALTER TABLE users ADD COLUMN account_status TEXT NOT NULL DEFAULT 'ACTIVE'");
                }
                statement.execute("UPDATE users SET account_status='ACTIVE' WHERE role='ADMIN'");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS evidence (
                        evidence_id TEXT PRIMARY KEY,
                        filename TEXT NOT NULL,
                        original_path TEXT NOT NULL,
                        vault_path TEXT NOT NULL DEFAULT '',
                        description TEXT NOT NULL DEFAULT '',
                        file_size INTEGER NOT NULL,
                        sha256_hash TEXT NOT NULL,
                        status TEXT NOT NULL DEFAULT 'REGISTERED',
                        registered_by INTEGER,
                        registered_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        FOREIGN KEY (registered_by) REFERENCES users(user_id)
                    )
                    """);
                boolean hasVaultPath = false;
                try (var columns = statement.executeQuery("PRAGMA table_info(evidence)")) {
                    while (columns.next()) {
                        if ("vault_path".equalsIgnoreCase(columns.getString("name"))) {
                            hasVaultPath = true;
                            break;
                        }
                    }
                }
                if (!hasVaultPath) {
                    statement.execute("ALTER TABLE evidence ADD COLUMN vault_path TEXT NOT NULL DEFAULT ''");
                }
                boolean hasDescription = false;
                try (var columns = statement.executeQuery("PRAGMA table_info(evidence)")) {
                    while (columns.next()) {
                        if ("description".equalsIgnoreCase(columns.getString("name"))) {
                            hasDescription = true;
                            break;
                        }
                    }
                }
                if (!hasDescription) {
                    statement.execute("ALTER TABLE evidence ADD COLUMN description TEXT NOT NULL DEFAULT ''");
                }
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS custody_events (
                        event_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        evidence_id TEXT NOT NULL,
                        event_type TEXT NOT NULL,
                        from_user TEXT,
                        to_user TEXT,
                        purpose TEXT NOT NULL,
                        remarks TEXT,
                        event_time TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        FOREIGN KEY (evidence_id) REFERENCES evidence(evidence_id)
                    )
                    """);
                ensureColumn(statement, "custody_events", "previous_hash", "TEXT");
                ensureColumn(statement, "custody_events", "event_hash", "TEXT");
                ensureColumn(statement, "custody_events", "recorded_by", "INTEGER");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS audit_log (
                        log_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        user_id INTEGER,
                        action TEXT NOT NULL,
                        evidence_id TEXT,
                        details TEXT,
                        event_time TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        FOREIGN KEY (user_id) REFERENCES users(user_id),
                        FOREIGN KEY (evidence_id) REFERENCES evidence(evidence_id)
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS signatures (
                        signature_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        evidence_id TEXT NOT NULL,
                        algorithm TEXT NOT NULL,
                        signature_value TEXT NOT NULL,
                        public_key_value TEXT NOT NULL,
                        created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        FOREIGN KEY (evidence_id) REFERENCES evidence(evidence_id)
                    )
                    """);
                ensureColumn(statement, "evidence", "current_version_path", "TEXT NOT NULL DEFAULT ''");
                ensureColumn(statement, "evidence", "is_sealed", "INTEGER NOT NULL DEFAULT 0");
                ensureColumn(statement, "evidence", "investigator_access_granted", "INTEGER NOT NULL DEFAULT 0");
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS change_proposals (
                        proposal_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        evidence_id TEXT NOT NULL,
                        submitted_by INTEGER NOT NULL,
                        proposal_path TEXT NOT NULL,
                        base_hash TEXT NOT NULL,
                        proposed_hash TEXT NOT NULL,
                        change_note TEXT NOT NULL,
                        status TEXT NOT NULL DEFAULT 'PENDING',
                        submitted_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        reviewed_by INTEGER,
                        reviewed_at TEXT,
                        review_note TEXT,
                        FOREIGN KEY (evidence_id) REFERENCES evidence(evidence_id),
                        FOREIGN KEY (submitted_by) REFERENCES users(user_id),
                        FOREIGN KEY (reviewed_by) REFERENCES users(user_id)
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS evidence_versions (
                        version_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        evidence_id TEXT NOT NULL,
                        version_number INTEGER NOT NULL,
                        version_path TEXT NOT NULL,
                        sha256_hash TEXT NOT NULL,
                        created_by INTEGER NOT NULL,
                        approved_by INTEGER NOT NULL,
                        change_note TEXT NOT NULL,
                        created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        UNIQUE(evidence_id, version_number),
                        FOREIGN KEY (evidence_id) REFERENCES evidence(evidence_id),
                        FOREIGN KEY (created_by) REFERENCES users(user_id),
                        FOREIGN KEY (approved_by) REFERENCES users(user_id)
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS evidence_access_grants (
                        evidence_id TEXT NOT NULL,
                        user_id INTEGER NOT NULL,
                        granted_by INTEGER NOT NULL,
                        granted_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        PRIMARY KEY(evidence_id, user_id),
                        FOREIGN KEY(evidence_id) REFERENCES evidence(evidence_id),
                        FOREIGN KEY(user_id) REFERENCES users(user_id),
                        FOREIGN KEY(granted_by) REFERENCES users(user_id)
                    )
                    """);
                statement.execute("""
                    CREATE TABLE IF NOT EXISTS verification_records (
                        verification_id INTEGER PRIMARY KEY AUTOINCREMENT,
                        evidence_id TEXT NOT NULL,
                        baseline_hash TEXT NOT NULL,
                        current_hash TEXT NOT NULL,
                        result TEXT NOT NULL,
                        verified_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        FOREIGN KEY (evidence_id) REFERENCES evidence(evidence_id)
                    )
                    """);
            }
            System.out.println("Database initialized at " + DATA_DIR.resolve("evidence.db").toAbsolutePath());
        } catch (Exception exception) {
            throw new IllegalStateException("Could not initialize the local evidence database.", exception);
        }
    }
}
