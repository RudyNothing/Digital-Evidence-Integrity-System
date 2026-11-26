package com.evidence.services;

import com.evidence.database.Database;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Chain-of-custody events with a SHA-256 hash link between newly recorded events. */
public final class CustodyService {
    public record CustodyEvent(long id, String evidenceId, String eventType, String fromUser,
                               String toUser, String purpose, String remarks, String eventTime,
                               String previousHash, String eventHash) {}
    public record IntegrityReport(boolean valid, int checked, String details) {}

    public void record(String evidenceId, String eventType, String fromUser, String toUser,
                       String purpose, String remarks, int actorId) {
        if (evidenceId == null || evidenceId.isBlank()) throw new IllegalArgumentException("Select evidence first.");
        if (eventType == null || !Set.of("RECEIVED", "TRANSFERRED", "ACCESSED", "SEALED", "OTHER").contains(eventType))
            throw new IllegalArgumentException("Choose a valid custody event type.");
        if (purpose == null || purpose.isBlank()) throw new IllegalArgumentException("Purpose is required.");
        try (Connection c = Database.getConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement q = c.prepareStatement("SELECT 1 FROM evidence WHERE evidence_id=?")) {
                    q.setString(1, evidenceId); try (ResultSet rs=q.executeQuery()) { if(!rs.next()) throw new IllegalArgumentException("Evidence record not found."); }
                }
                String previous = "GENESIS";
                try (PreparedStatement q = c.prepareStatement("SELECT event_hash FROM custody_events WHERE event_hash IS NOT NULL ORDER BY event_id DESC LIMIT 1"); ResultSet rs=q.executeQuery()) {
                    if (rs.next()) previous = rs.getString(1);
                }
                String time = Instant.now().toString();
                String canonical = String.join("|", evidenceId, eventType, nullSafe(fromUser), nullSafe(toUser), purpose.trim(), nullSafe(remarks), time, previous);
                String hash = sha256(canonical);
                try (PreparedStatement s = c.prepareStatement("INSERT INTO custody_events(evidence_id,event_type,from_user,to_user,purpose,remarks,event_time,previous_hash,event_hash,recorded_by) VALUES(?,?,?,?,?,?,?,?,?,?)")) {
                    s.setString(1,evidenceId); s.setString(2,eventType); s.setString(3,emptyToNull(fromUser)); s.setString(4,emptyToNull(toUser));
                    s.setString(5,purpose.trim()); s.setString(6,emptyToNull(remarks)); s.setString(7,time); s.setString(8,previous); s.setString(9,hash); s.setInt(10,actorId); s.executeUpdate();
                }
                try (PreparedStatement s = c.prepareStatement("INSERT INTO audit_log(user_id,action,evidence_id,details) VALUES(?,?,?,?)")) {
                    s.setInt(1,actorId); s.setString(2,"CUSTODY_EVENT_"+eventType); s.setString(3,evidenceId); s.setString(4,"Custody event hash: "+hash); s.executeUpdate();
                }
                c.commit();
            } catch (Exception ex) { c.rollback(); if(ex instanceof RuntimeException re) throw re; throw new IllegalStateException(ex); }
        } catch (SQLException ex) { throw new IllegalStateException("Could not record custody event.",ex); }
    }


    /** True when the evidence is sealed and normal access restrictions apply. */
    public boolean isSealed(String evidenceId) {
        try (Connection c = Database.getConnection(); PreparedStatement s = c.prepareStatement("SELECT is_sealed FROM evidence WHERE evidence_id=?")) {
            s.setString(1, evidenceId);
            try (ResultSet r = s.executeQuery()) { return r.next() && r.getInt(1) == 1; }
        } catch (SQLException ex) { throw new IllegalStateException("Could not check evidence seal status.", ex); }
    }

    /** Admins always retain access; sealed items are hidden from viewers and require explicit investigator grant. */
    public boolean canOpen(String evidenceId, String role, int userId) {
        if ("ADMIN".equals(role)) return true;
        try (Connection c = Database.getConnection(); PreparedStatement s = c.prepareStatement("SELECT is_sealed, investigator_access_granted FROM evidence WHERE evidence_id=?")) {
            s.setString(1, evidenceId);
            try (ResultSet r = s.executeQuery()) {
                if (!r.next()) return false;
                if (r.getInt("is_sealed") == 0) return true;
                if (!"INVESTIGATOR".equals(role)) return false;
                try (PreparedStatement g = c.prepareStatement("SELECT 1 FROM evidence_access_grants WHERE evidence_id=? AND user_id=?")) {
                    g.setString(1, evidenceId); g.setInt(2, userId);
                    try (ResultSet granted = g.executeQuery()) { return granted.next(); }
                }
            }
        } catch (SQLException ex) { throw new IllegalStateException("Could not check evidence access.", ex); }
    }

    public void setSealed(String evidenceId, boolean sealed) {
        try (Connection c = Database.getConnection(); PreparedStatement s = c.prepareStatement("UPDATE evidence SET is_sealed=?, investigator_access_granted=CASE WHEN ?=0 THEN 0 ELSE investigator_access_granted END WHERE evidence_id=?")) {
            s.setInt(1, sealed ? 1 : 0); s.setInt(2, sealed ? 1 : 0); s.setString(3, evidenceId);
            if (s.executeUpdate() != 1) throw new IllegalArgumentException("Evidence record not found.");
        } catch (SQLException ex) { throw new IllegalStateException("Could not update evidence seal status.", ex); }
    }

    public void grantInvestigatorAccess(String evidenceId, int investigatorUserId, int adminUserId, boolean grant) {
        try (Connection c = Database.getConnection()) {
            try (PreparedStatement check = c.prepareStatement("SELECT is_sealed FROM evidence WHERE evidence_id=?")) {
                check.setString(1, evidenceId);
                try (ResultSet r = check.executeQuery()) {
                    if (!r.next() || r.getInt(1) != 1) throw new IllegalArgumentException("Evidence must be sealed before investigator access can be managed.");
                }
            }
            try (PreparedStatement check = c.prepareStatement("SELECT role,account_status FROM users WHERE user_id=?")) {
                check.setInt(1, investigatorUserId);
                try (ResultSet r = check.executeQuery()) {
                    if (!r.next() || !"INVESTIGATOR".equals(r.getString("role")) || !"ACTIVE".equals(r.getString("account_status")))
                        throw new IllegalArgumentException("Choose an active investigator account.");
                }
            }
            if (grant) {
                try (PreparedStatement s = c.prepareStatement("INSERT OR REPLACE INTO evidence_access_grants(evidence_id,user_id,granted_by) VALUES(?,?,?)")) {
                    s.setString(1, evidenceId); s.setInt(2, investigatorUserId); s.setInt(3, adminUserId); s.executeUpdate();
                }
            } else {
                try (PreparedStatement s = c.prepareStatement("DELETE FROM evidence_access_grants WHERE evidence_id=? AND user_id=?")) {
                    s.setString(1, evidenceId); s.setInt(2, investigatorUserId); s.executeUpdate();
                }
            }
        } catch (SQLException ex) { throw new IllegalStateException("Could not update investigator access.", ex); }
    }

    public List<CustodyEvent> history(String evidenceId) {
        List<CustodyEvent> out=new ArrayList<>();
        String sql="SELECT event_id,evidence_id,event_type,from_user,to_user,purpose,remarks,event_time,previous_hash,event_hash FROM custody_events WHERE evidence_id=? ORDER BY event_id";
        try(Connection c=Database.getConnection(); PreparedStatement s=c.prepareStatement(sql)) {
            s.setString(1,evidenceId); try(ResultSet r=s.executeQuery()) { while(r.next()) out.add(new CustodyEvent(r.getLong(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getString(8),r.getString(9),r.getString(10))); }
            return out;
        } catch(SQLException ex) { throw new IllegalStateException("Could not load custody history.",ex); }
    }

    public IntegrityReport verifyChain() {
        String sql="SELECT event_id,evidence_id,event_type,from_user,to_user,purpose,remarks,event_time,previous_hash,event_hash FROM custody_events WHERE event_hash IS NOT NULL ORDER BY event_id";
        int checked=0; String expectedPrevious="GENESIS";
        try(Connection c=Database.getConnection(); Statement s=c.createStatement(); ResultSet r=s.executeQuery(sql)) {
            while(r.next()) {
                long id=r.getLong("event_id"); String previous=r.getString("previous_hash");
                // Legacy events without hashes are intentionally outside the hash-linked chain.
                if (!Objects.equals(expectedPrevious,previous)) return new IntegrityReport(false,checked,"Chain link mismatch at custody event #"+id+".");
                String canonical=String.join("|",r.getString("evidence_id"),r.getString("event_type"),nullSafe(r.getString("from_user")),nullSafe(r.getString("to_user")),r.getString("purpose"),nullSafe(r.getString("remarks")),r.getString("event_time"),previous);
                String actual=sha256(canonical);
                if(!actual.equals(r.getString("event_hash"))) return new IntegrityReport(false,checked,"Hash mismatch at custody event #"+id+".");
                expectedPrevious=actual; checked++;
            }
            return new IntegrityReport(true,checked,checked==0?"No hash-linked custody events exist yet.":"All "+checked+" hash-linked custody events passed verification.");
        } catch(SQLException ex) { throw new IllegalStateException("Could not verify custody history.",ex); }
    }

    private static String sha256(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch(Exception ex) { throw new IllegalStateException("SHA-256 is unavailable.",ex); }
    }
    private static String nullSafe(String s) { return s==null?"":s; }
    private static String emptyToNull(String s) { return s==null||s.isBlank()?null:s.trim(); }
}
