package com.evidence.services;

import com.evidence.database.Database;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.*;
import java.util.*;

/** Versioned change proposals. The registered evidence file is never overwritten. */
public class ChangeService {
    private static final Path PROPOSAL_DIR = Path.of("data", "proposals");
    private static final Path VERSION_DIR = Path.of("data", "versions");

    public Path visiblePath(EvidenceService.EvidenceRecord record) {
        try (Connection c = Database.getConnection(); PreparedStatement s = c.prepareStatement(
                "SELECT current_version_path FROM evidence WHERE evidence_id=?")) {
            s.setString(1, record.evidenceId());
            try (ResultSet r=s.executeQuery()) {
                if (r.next()) {
                    String current = r.getString(1);
                    if (current != null && !current.isBlank() && Files.isRegularFile(Path.of(current))) return Path.of(current);
                }
            }
            return Path.of(record.vaultPath());
        } catch (SQLException e) { throw new IllegalStateException("Could not resolve approved evidence version.", e); }
    }

    public Proposal submit(EvidenceService.EvidenceRecord record, String editedText, String note, int userId) {
        if (editedText == null) throw new IllegalArgumentException("No proposed content was supplied.");
        String cleanNote = note == null ? "" : note.trim();
        if (cleanNote.isBlank() || cleanNote.length() > 500) throw new IllegalArgumentException("Enter a change note (maximum 500 characters).");
        Path base = visiblePath(record);
        try {
            String baseHash = hash(base);
            String extension = extension(record.filename());
            Files.createDirectories(PROPOSAL_DIR);
            Path proposal = PROPOSAL_DIR.resolve(record.evidenceId() + "-" + UUID.randomUUID() + extension);
            Files.writeString(proposal, editedText, StandardOpenOption.CREATE_NEW);
            String proposedHash = hash(proposal);
            try (Connection c = Database.getConnection()) {
                c.setAutoCommit(false);
                try (PreparedStatement s = c.prepareStatement("INSERT INTO change_proposals(evidence_id,submitted_by,proposal_path,base_hash,proposed_hash,change_note) VALUES(?,?,?,?,?,?)")) {
                    s.setString(1, record.evidenceId()); s.setInt(2,userId); s.setString(3,proposal.toAbsolutePath().normalize().toString());
                    s.setString(4,baseHash); s.setString(5,proposedHash); s.setString(6,cleanNote); s.executeUpdate();
                    audit(c,userId,"CHANGE_PROPOSED",record.evidenceId(),"Proposed change; base SHA-256="+baseHash+"; proposed SHA-256="+proposedHash+"; note="+cleanNote);
                    c.commit();
                } catch(Exception ex) { c.rollback(); Files.deleteIfExists(proposal); if (ex instanceof RuntimeException re) throw re; throw new IllegalStateException("Could not record proposal.", ex); }
            }
            return new Proposal(0,record.evidenceId(),record.filename(),"",proposal.toString(),baseHash,proposedHash,cleanNote,"PENDING","","");
        } catch (IOException | SQLException e) { throw new IllegalStateException("Could not save change proposal: "+e.getMessage(),e); }
    }

    /** Submit a binary or Office/PDF working copy without decoding or rewriting its bytes. */
    public Proposal submitFile(EvidenceService.EvidenceRecord record, Path editedFile, String note, int userId) {
        if (editedFile == null || !Files.isRegularFile(editedFile)) throw new IllegalArgumentException("Select an edited working-copy file.");
        String cleanNote = note == null ? "" : note.trim();
        if (cleanNote.isBlank() || cleanNote.length() > 500) throw new IllegalArgumentException("Enter a change note (maximum 500 characters).");
        Path base = visiblePath(record);
        try {
            String baseHash = hash(base);
            String proposedHash = hash(editedFile);
            if (baseHash.equals(proposedHash)) throw new IllegalArgumentException("The selected file has not changed from the approved version.");
            String extension = extension(record.filename());
            Files.createDirectories(PROPOSAL_DIR);
            Path proposal = PROPOSAL_DIR.resolve(record.evidenceId() + "-" + UUID.randomUUID() + extension);
            Files.copy(editedFile, proposal, StandardCopyOption.COPY_ATTRIBUTES);
            try (Connection c = Database.getConnection()) {
                c.setAutoCommit(false);
                try (PreparedStatement s = c.prepareStatement("INSERT INTO change_proposals(evidence_id,submitted_by,proposal_path,base_hash,proposed_hash,change_note) VALUES(?,?,?,?,?,?)")) {
                    s.setString(1, record.evidenceId()); s.setInt(2,userId); s.setString(3,proposal.toAbsolutePath().normalize().toString());
                    s.setString(4,baseHash); s.setString(5,proposedHash); s.setString(6,cleanNote); s.executeUpdate();
                    audit(c,userId,"CHANGE_PROPOSED",record.evidenceId(),"Proposed file revision; base SHA-256="+baseHash+"; proposed SHA-256="+proposedHash+"; note="+cleanNote);
                    c.commit();
                } catch(Exception ex) { c.rollback(); Files.deleteIfExists(proposal); if (ex instanceof RuntimeException re) throw re; throw new IllegalStateException("Could not record proposal.", ex); }
            }
            return new Proposal(0,record.evidenceId(),record.filename(),"",proposal.toString(),baseHash,proposedHash,cleanNote,"PENDING","","");
        } catch (IOException | SQLException e) { throw new IllegalStateException("Could not save file proposal: "+e.getMessage(),e); }
    }

    public List<Proposal> pending() { return list("PENDING"); }
    public List<Proposal> history(String evidenceId) { return listForEvidence(evidenceId); }

    private List<Proposal> list(String status) {
        List<Proposal> out=new ArrayList<>();
        String sql="SELECT p.*,e.filename,u.username AS submitter FROM change_proposals p JOIN evidence e ON e.evidence_id=p.evidence_id JOIN users u ON u.user_id=p.submitted_by WHERE p.status=? ORDER BY p.submitted_at";
        try(Connection c=Database.getConnection();PreparedStatement s=c.prepareStatement(sql)) { s.setString(1,status); try(ResultSet r=s.executeQuery()){while(r.next())out.add(toProposal(r));} return out; }
        catch(SQLException e){throw new IllegalStateException("Could not load proposals.",e);}
    }
    private List<Proposal> listForEvidence(String id) {
        List<Proposal> out=new ArrayList<>();
        String sql="SELECT p.*,e.filename,u.username AS submitter FROM change_proposals p JOIN evidence e ON e.evidence_id=p.evidence_id JOIN users u ON u.user_id=p.submitted_by WHERE p.evidence_id=? ORDER BY p.submitted_at DESC";
        try(Connection c=Database.getConnection();PreparedStatement s=c.prepareStatement(sql)){s.setString(1,id);try(ResultSet r=s.executeQuery()){while(r.next())out.add(toProposal(r));}return out;}
        catch(SQLException e){throw new IllegalStateException("Could not load change history.",e);}
    }
    private Proposal toProposal(ResultSet r)throws SQLException{return new Proposal(r.getInt("proposal_id"),r.getString("evidence_id"),r.getString("filename"),r.getString("submitter"),r.getString("proposal_path"),r.getString("base_hash"),r.getString("proposed_hash"),r.getString("change_note"),r.getString("status"),r.getString("submitted_at"),Objects.toString(r.getString("review_note"),""));}

    public void review(int proposalId, int adminId, boolean approve, String reviewNote) {
        String status=approve?"APPROVED":"REJECTED";
        try(Connection c=Database.getConnection()) {
            c.setAutoCommit(false);
            try {
                String evidenceId, path, baseHash, proposedHash, note; int submitter;
                try(PreparedStatement s=c.prepareStatement("SELECT * FROM change_proposals WHERE proposal_id=? AND status='PENDING'")){s.setInt(1,proposalId);try(ResultSet r=s.executeQuery()){if(!r.next())throw new IllegalStateException("This proposal has already been reviewed or no longer exists."); evidenceId=r.getString("evidence_id");path=r.getString("proposal_path");baseHash=r.getString("base_hash");proposedHash=r.getString("proposed_hash");note=r.getString("change_note");submitter=r.getInt("submitted_by");}}
                if (approve) {
                    Path proposed=Path.of(path);
                    if(!Files.isRegularFile(proposed) || !hash(proposed).equals(proposedHash)) throw new IllegalStateException("Proposal file is missing or its integrity check failed. It cannot be approved.");
                    String currentPath;
                    try(PreparedStatement s=c.prepareStatement("SELECT current_version_path,vault_path FROM evidence WHERE evidence_id=?")){s.setString(1,evidenceId);try(ResultSet r=s.executeQuery()){r.next();String cp=r.getString(1);currentPath=cp==null||cp.isBlank()?r.getString(2):cp;}}
                    if(!hash(Path.of(currentPath)).equals(baseHash)) throw new IllegalStateException("The approved version changed after this proposal was created. Reject this stale proposal and submit a new one.");
                    int next=1;try(PreparedStatement s=c.prepareStatement("SELECT COALESCE(MAX(version_number),0)+1 FROM evidence_versions WHERE evidence_id=?")){s.setString(1,evidenceId);try(ResultSet r=s.executeQuery()){r.next();next=r.getInt(1);}}
                    Files.createDirectories(VERSION_DIR);String ext=extension(proposed.getFileName().toString());Path version=VERSION_DIR.resolve(evidenceId+"-v"+next+ext);
                    Files.copy(proposed,version,StandardCopyOption.COPY_ATTRIBUTES);
                    try(PreparedStatement s=c.prepareStatement("INSERT INTO evidence_versions(evidence_id,version_number,version_path,sha256_hash,created_by,approved_by,change_note) VALUES(?,?,?,?,?,?,?)")){s.setString(1,evidenceId);s.setInt(2,next);s.setString(3,version.toAbsolutePath().normalize().toString());s.setString(4,proposedHash);s.setInt(5,submitter);s.setInt(6,adminId);s.setString(7,note);s.executeUpdate();}
                    try(PreparedStatement s=c.prepareStatement("UPDATE evidence SET current_version_path=? WHERE evidence_id=?")){s.setString(1,version.toAbsolutePath().normalize().toString());s.setString(2,evidenceId);s.executeUpdate();}
                }
                try(PreparedStatement s=c.prepareStatement("UPDATE change_proposals SET status=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP,review_note=? WHERE proposal_id=?")){s.setString(1,status);s.setInt(2,adminId);s.setString(3,reviewNote==null?"":reviewNote.trim());s.setInt(4,proposalId);s.executeUpdate();}
                audit(c,adminId,approve?"CHANGE_APPROVED":"CHANGE_REJECTED",evidenceId,"Proposal #"+proposalId+" "+status+"; proposed SHA-256="+proposedHash+"; review note="+(reviewNote==null?"":reviewNote));
                c.commit();
                if(!approve) try { Files.deleteIfExists(Path.of(path)); } catch(IOException ignored) {}
                else try { Files.deleteIfExists(Path.of(path)); } catch(IOException ignored) {}
            } catch(Exception e){c.rollback();if(e instanceof RuntimeException re)throw re;throw new IllegalStateException(e);} finally{c.setAutoCommit(true);}
        } catch(SQLException e){throw new IllegalStateException("Could not review proposal.",e);}
    }
    private static String extension(String name){int i=name.lastIndexOf('.');return i>0&&name.length()-i<12?name.substring(i):".txt";}
    private static String hash(Path path)throws IOException{try{MessageDigest d=MessageDigest.getInstance("SHA-256");try(var in=Files.newInputStream(path)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)d.update(b,0,n);}return HexFormat.of().formatHex(d.digest());}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private static void audit(Connection c,int userId,String action,String evidenceId,String details)throws SQLException{try(PreparedStatement s=c.prepareStatement("INSERT INTO audit_log(user_id,action,evidence_id,details) VALUES(?,?,?,?)")){s.setInt(1,userId);s.setString(2,action);s.setString(3,evidenceId);s.setString(4,details);s.executeUpdate();}}
    public record Proposal(int id,String evidenceId,String filename,String submittedBy,String proposalPath,String baseHash,String proposedHash,String changeNote,String status,String submittedAt,String reviewNote){}
}
