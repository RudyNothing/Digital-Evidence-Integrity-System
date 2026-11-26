package com.evidence.services;

import com.evidence.database.Database;
import com.evidence.services.EvidenceService.EvidenceRecord;
import com.evidence.services.CustodyService.CustodyEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Report generation for evidence, custody history and integrity checks. */
public final class ReportService {
    public void exportEvidenceReportPdf(EvidenceRecord e, Path output) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("DIGITAL EVIDENCE INTEGRITY SYSTEM"); lines.add("EVIDENCE REPORT"); lines.add("");
        add(lines,"Report generated (UTC)", Instant.now().toString()); add(lines,"Evidence ID",e.evidenceId());
        add(lines,"Filename",e.filename()); add(lines,"Description",e.description()); add(lines,"Status",e.status());
        add(lines,"Registered by",e.registeredBy()); add(lines,"Registered at",e.registeredAt());
        add(lines,"File size (bytes)",Long.toString(e.fileSize())); add(lines,"Original SHA-256",e.sha256Hash());
        add(lines,"Sealed", isSealed(e.evidenceId()) ? "YES" : "NO");
        String[] v = latestVerification(e.evidenceId());
        add(lines,"Latest verification result",v[0]); add(lines,"Latest verification time",v[1]);
        add(lines,"Latest computed SHA-256",v[2]);
        lines.add(""); lines.add("CUSTODY HISTORY");
        List<CustodyEvent> events = new CustodyService().history(e.evidenceId());
        if(events.isEmpty()) lines.add("No custody events recorded.");
        for(CustodyEvent c:events){ lines.add("Event #"+c.id()+" | "+c.eventType()+" | "+c.eventTime());
            add(lines,"  From",c.fromUser()); add(lines,"  To",c.toUser()); add(lines,"  Purpose",c.purpose()); add(lines,"  Remarks",c.remarks());
            add(lines,"  Previous hash",c.previousHash()); add(lines,"  Event hash",c.eventHash()); lines.add(""); }
        CustodyService.IntegrityReport chain = new CustodyService().verifyChain();
        add(lines,"Current custody-chain check",chain.valid()?"PASS":"FAIL"); add(lines,"Chain details",chain.details());
        lines.add(""); lines.add("This report reflects data currently recorded in the local database. Historical verification results are not a substitute for a fresh verification.");
        writeSimplePdf(lines,output);
    }

    public void exportCustodyCsv(EvidenceRecord e, Path output) throws IOException {
        List<String> rows=new ArrayList<>(); rows.add(csvRow("event_id","evidence_id","event_type","from_user","to_user","purpose","remarks","event_time","previous_hash","event_hash"));
        for(CustodyEvent c:new CustodyService().history(e.evidenceId())) rows.add(csvRow(Long.toString(c.id()),c.evidenceId(),c.eventType(),c.fromUser(),c.toUser(),c.purpose(),c.remarks(),c.eventTime(),c.previousHash(),c.eventHash()));
        Files.write(output,rows,StandardCharsets.UTF_8);
    }

    public void exportEvidenceRegisterCsv(Path output) throws IOException {
        List<String> rows=new ArrayList<>(); rows.add(csvRow("evidence_id","filename","description","file_size_bytes","sha256_hash","status","registered_by","registered_at","sealed","latest_verification","latest_verification_time"));
        String sql="SELECT e.evidence_id,e.filename,e.description,e.file_size,e.sha256_hash,e.status,COALESCE(u.username,'Unknown'),e.registered_at,e.is_sealed,(SELECT v.result FROM verification_records v WHERE v.evidence_id=e.evidence_id ORDER BY v.verification_id DESC LIMIT 1),(SELECT v.verified_at FROM verification_records v WHERE v.evidence_id=e.evidence_id ORDER BY v.verification_id DESC LIMIT 1) FROM evidence e LEFT JOIN users u ON u.user_id=e.registered_by ORDER BY e.registered_at";
        try(Connection c=Database.getConnection(); Statement s=c.createStatement(); ResultSet r=s.executeQuery(sql)) { while(r.next()) rows.add(csvRow(r.getString(1),r.getString(2),r.getString(3),r.getString(4),r.getString(5),r.getString(6),r.getString(7),r.getString(8),r.getInt(9)==1?"YES":"NO",r.getString(10),r.getString(11))); }
        catch(SQLException ex){throw new IOException("Could not export evidence register: "+ex.getMessage(),ex);} Files.write(output,rows,StandardCharsets.UTF_8);
    }

    public void exportIntegrityReportPdf(EvidenceRecord e, Path output) throws IOException {
        List<String> lines=new ArrayList<>(); lines.add("DIGITAL EVIDENCE INTEGRITY SYSTEM"); lines.add("INTEGRITY REPORT"); lines.add("");
        add(lines,"Report generated (UTC)",Instant.now().toString()); add(lines,"Evidence ID",e.evidenceId()); add(lines,"Filename",e.filename()); add(lines,"Expected SHA-256",e.sha256Hash());
        String[] v=latestVerification(e.evidenceId()); add(lines,"Last recorded result",v[0]); add(lines,"Last recorded time",v[1]); add(lines,"Last computed SHA-256",v[2]);
        lines.add(""); lines.add("VERIFICATION HISTORY");
        try(Connection c=Database.getConnection(); PreparedStatement p=c.prepareStatement("SELECT verified_at,result,baseline_hash,current_hash FROM verification_records WHERE evidence_id=? ORDER BY verification_id")){p.setString(1,e.evidenceId());try(ResultSet r=p.executeQuery()){boolean any=false;while(r.next()){any=true;lines.add(r.getString(1)+" | "+r.getString(2));add(lines,"  Baseline",r.getString(3));add(lines,"  Computed",r.getString(4));lines.add("");}if(!any)lines.add("No verification records yet. Run Verify selected evidence to create one.");}}
        catch(SQLException ex){throw new IOException("Could not read verification history: "+ex.getMessage(),ex);}
        CustodyService.IntegrityReport chain=new CustodyService().verifyChain(); add(lines,"Current custody-chain check",chain.valid()?"PASS":"FAIL"); add(lines,"Chain details",chain.details());
        lines.add("");lines.add("For a current integrity result, run verification in the application before generating this report."); writeSimplePdf(lines,output);
    }

    private boolean isSealed(String id){try(Connection c=Database.getConnection();PreparedStatement p=c.prepareStatement("SELECT is_sealed FROM evidence WHERE evidence_id=?")){p.setString(1,id);try(ResultSet r=p.executeQuery()){return r.next()&&r.getInt(1)==1;}}catch(SQLException ex){throw new IllegalStateException(ex);}}
    private String[] latestVerification(String id){try(Connection c=Database.getConnection();PreparedStatement p=c.prepareStatement("SELECT result,verified_at,current_hash FROM verification_records WHERE evidence_id=? ORDER BY verification_id DESC LIMIT 1")){p.setString(1,id);try(ResultSet r=p.executeQuery()){return r.next()?new String[]{safe(r.getString(1)),safe(r.getString(2)),safe(r.getString(3))}:new String[]{"NOT YET VERIFIED","—","—"};}}catch(SQLException ex){throw new IllegalStateException(ex);}}
    private static void add(List<String> lines,String label,String value){lines.add(label+": "+safe(value));}
    private static String safe(String s){return s==null||s.isBlank()?"—":s.replace('\n',' ').replace('\r',' ');}
    private static String csvRow(String... values){StringJoiner j=new StringJoiner(",");for(String v:values){String x=v==null?"":v;j.add("\""+x.replace("\"","\"\"")+"\"");}return j.toString();}

    // Small dependency-free PDF writer; uses standard Helvetica and creates additional pages as needed.
    private static void writeSimplePdf(List<String> source,Path output)throws IOException{
        List<String> lines=new ArrayList<>();for(String s:source){String t=s==null?"":s;while(t.length()>92){lines.add(t.substring(0,92));t=t.substring(92);}lines.add(t);}
        List<List<String>> pages=new ArrayList<>();for(int i=0;i<lines.size();i+=48)pages.add(lines.subList(i,Math.min(i+48,lines.size())));if(pages.isEmpty())pages.add(List.of("Empty report"));
        int n=3+pages.size()*2;List<byte[]> objects=new ArrayList<>();objects.add(null);objects.add(null);objects.add(null);
        StringBuilder kids=new StringBuilder();for(int i=0;i<pages.size();i++)kids.append(3+i*2).append(" 0 R ");
        objects.set(1,bytes("<< /Type /Catalog /Pages 2 0 R >>"));objects.set(2,bytes("<< /Type /Pages /Kids ["+kids+"] /Count "+pages.size()+" >>"));
        for(int i=0;i<pages.size();i++){int pageObj=3+i*2, streamObj=pageObj+1;StringBuilder content=new StringBuilder("BT /F1 10 Tf 48 790 Td 13 TL\n");for(String line:pages.get(i)){content.append("(").append(pdfEscape(line)).append(") Tj T*\n");}content.append("ET");byte[] stream=bytes(content.toString());objects.add(bytes("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 842] /Resources << /Font << /F1 "+(3+pages.size()*2)+" 0 R >> >> /Contents "+streamObj+" 0 R >>"));objects.add(bytes("<< /Length "+stream.length+" >>\nstream\n"+content+"\nendstream"));}
        int fontId=3+pages.size()*2;objects.add(bytes("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"));
        StringBuilder pdf=new StringBuilder("%PDF-1.4\n");List<Integer> offsets=new ArrayList<>();offsets.add(0);for(int i=1;i<objects.size();i++){offsets.add(pdf.toString().getBytes(StandardCharsets.ISO_8859_1).length);pdf.append(i).append(" 0 obj\n").append(new String(objects.get(i),StandardCharsets.ISO_8859_1)).append("\nendobj\n");}int xref=pdf.toString().getBytes(StandardCharsets.ISO_8859_1).length;pdf.append("xref\n0 ").append(objects.size()).append("\n0000000000 65535 f \n");for(int i=1;i<offsets.size();i++)pdf.append(String.format(Locale.ROOT,"%010d 00000 n \n",offsets.get(i)));pdf.append("trailer\n<< /Size ").append(objects.size()).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF");Files.write(output,pdf.toString().getBytes(StandardCharsets.ISO_8859_1));
    }
    private static String pdfEscape(String s){StringBuilder b=new StringBuilder();for(char c:s.toCharArray()){if(c<32||c>126)c='?';if(c=='('||c==')'||c=='\\')b.append('\\');b.append(c);}return b.toString();}
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.ISO_8859_1);}
}
