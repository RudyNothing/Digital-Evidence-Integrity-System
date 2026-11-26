package com.evidence.services;

import com.evidence.database.Database;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.*;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

public class EvidenceService {
    private static final Path VAULT_DIR = Path.of("data", "vault");

    public EvidenceRecord registerEvidence(Path source, String description, int userId) {
        if (source == null || !Files.isRegularFile(source) || !Files.isReadable(source)) {
            throw new IllegalArgumentException("Choose a readable file to register.");
        }
        String cleanDescription = description == null ? "" : description.trim();
        if (cleanDescription.length() > 500) {
            throw new IllegalArgumentException("Description must be 500 characters or fewer.");
        }

        String evidenceId = "EVD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        Path vaultPath = VAULT_DIR.resolve(evidenceId + ".bin");
        try {
            Files.createDirectories(VAULT_DIR);
            MessageDigest digest = sha256();
            long bytes = 0;
            try (InputStream in = Files.newInputStream(source);
                 OutputStream out = Files.newOutputStream(vaultPath, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                    out.write(buffer, 0, count);
                    bytes += count;
                }
            }
            String hash = HexFormat.of().formatHex(digest.digest());
            String filename = source.getFileName() == null ? "evidence.bin" : source.getFileName().toString();

            try (Connection c = Database.getConnection()) {
                c.setAutoCommit(false);
                try (PreparedStatement insert = c.prepareStatement("""
                        INSERT INTO evidence
                        (evidence_id, filename, original_path, vault_path, description, file_size, sha256_hash,
                         status, registered_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, 'REGISTERED', ?)
                        """)) {
                    insert.setString(1, evidenceId);
                    insert.setString(2, filename);
                    insert.setString(3, source.toAbsolutePath().normalize().toString());
                    insert.setString(4, vaultPath.toAbsolutePath().normalize().toString());
                    insert.setString(5, cleanDescription);
                    insert.setLong(6, bytes);
                    insert.setString(7, hash);
                    insert.setInt(8, userId);
                    insert.executeUpdate();
                    audit(c, userId, "EVIDENCE_REGISTERED", evidenceId,
                            "Registered file " + filename + "; size=" + bytes + " bytes; SHA-256=" + hash);
                    c.commit();
                } catch (Exception e) {
                    c.rollback();
                    throw e;
                } finally {
                    c.setAutoCommit(true);
                }
            }
            return new EvidenceRecord(evidenceId, filename, source.toAbsolutePath().normalize().toString(),
                    vaultPath.toAbsolutePath().normalize().toString(), cleanDescription, bytes, hash, "REGISTERED", "", "");
        } catch (Exception e) {
            try { Files.deleteIfExists(vaultPath); } catch (IOException ignored) {}
            if (e instanceof IllegalArgumentException iae) throw iae;
            throw new IllegalStateException("Evidence could not be registered: " + e.getMessage(), e);
        }
    }

    public VerificationResult verifyEvidence(String evidenceId, int userId) {
        EvidenceRecord record = findById(evidenceId);
        if (record == null) throw new IllegalArgumentException("Evidence record not found.");
        Path vault = Path.of(record.vaultPath());
        String currentHash;
        String result;
        String details;
        try {
            if (record.vaultPath().isBlank() || !Files.isRegularFile(vault) || !Files.isReadable(vault)) {
                currentHash = "UNAVAILABLE";
                result = "FILE_MISSING";
                details = "Stored evidence copy is missing or unreadable.";
            } else {
                currentHash = hashFile(vault);
                boolean match = MessageDigest.isEqual(
                        record.sha256Hash().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                        currentHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                result = match ? "PASS" : "MISMATCH";
                details = match ? "Stored evidence copy matches the registration hash."
                        : "Stored evidence copy differs from the registration hash.";
            }
            try (Connection c = Database.getConnection()) {
                c.setAutoCommit(false);
                try (PreparedStatement insert = c.prepareStatement("""
                        INSERT INTO verification_records
                        (evidence_id, baseline_hash, current_hash, result)
                        VALUES (?, ?, ?, ?)
                        """)) {
                    insert.setString(1, record.evidenceId());
                    insert.setString(2, record.sha256Hash());
                    insert.setString(3, currentHash);
                    insert.setString(4, result);
                    insert.executeUpdate();
                    audit(c, userId, "EVIDENCE_VERIFIED", record.evidenceId(),
                            "Verification result=" + result + "; current SHA-256=" + currentHash);
                    c.commit();
                } catch (Exception e) {
                    c.rollback();
                    throw e;
                } finally {
                    c.setAutoCommit(true);
                }
            }
            return new VerificationResult(record.evidenceId(), record.sha256Hash(), currentHash, result, details);
        } catch (SQLException | IOException e) {
            throw new IllegalStateException("Could not verify evidence: " + e.getMessage(), e);
        }
    }

    public List<EvidenceRecord> searchEvidence(String query) {
        String term = query == null ? "" : query.trim();
        List<EvidenceRecord> records = new ArrayList<>();
        String sql = """
                SELECT e.evidence_id, e.filename, e.original_path, e.vault_path, e.description, e.file_size,
                       e.sha256_hash, e.status, COALESCE(u.username, 'Unknown') AS registered_by,
                       e.registered_at
                FROM evidence e LEFT JOIN users u ON e.registered_by = u.user_id
                WHERE (? = '' OR e.evidence_id LIKE ? OR e.filename LIKE ? OR e.sha256_hash LIKE ?)
                ORDER BY e.registered_at DESC
                """;
        try (Connection c = Database.getConnection(); PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, term);
            String like = "%" + term + "%";
            s.setString(2, like);
            s.setString(3, like);
            s.setString(4, like);
            try (ResultSet r = s.executeQuery()) {
                while (r.next()) records.add(new EvidenceRecord(
                        r.getString("evidence_id"), r.getString("filename"), r.getString("original_path"),
                        r.getString("vault_path"), r.getString("description"), r.getLong("file_size"), r.getString("sha256_hash"),
                        r.getString("status"), r.getString("registered_by"), r.getString("registered_at")));
            }
            return records;
        } catch (SQLException e) {
            throw new IllegalStateException("Could not load evidence records.", e);
        }
    }

    private EvidenceRecord findById(String evidenceId) {
        for (EvidenceRecord record : searchEvidence(evidenceId)) {
            if (record.evidenceId().equals(evidenceId)) return record;
        }
        return null;
    }

    private static String hashFile(Path path) throws IOException {
        MessageDigest digest = sha256();
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = in.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable in this Java runtime.", e);
        }
    }

    private static void audit(Connection c, int userId, String action, String evidenceId, String details)
            throws SQLException {
        try (PreparedStatement s = c.prepareStatement(
                "INSERT INTO audit_log (user_id, action, evidence_id, details) VALUES (?, ?, ?, ?)")) {
            s.setInt(1, userId);
            s.setString(2, action);
            s.setString(3, evidenceId);
            s.setString(4, details);
            s.executeUpdate();
        }
    }

    public record EvidenceRecord(String evidenceId, String filename, String originalPath, String vaultPath,
                                 String description, long fileSize, String sha256Hash, String status,
                                 String registeredBy, String registeredAt) {}
    public record VerificationResult(String evidenceId, String baselineHash, String currentHash,
                                    String result, String details) {}
}
