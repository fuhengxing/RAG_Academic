import java.sql.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public class DumpChunks {
    // args: [dbPassword=123456] [dbName=ragadb] [outFile]
    public static void main(String[] args) throws Exception {
        String pwd = args.length > 0 ? args[0] : "123456";
        String db = args.length > 1 && !args[1].isBlank() ? args[1] : "ragadb";
        String out = args.length > 2 ? args[2] : System.getProperty("user.dir") + "/db_dump.txt";
        String serverUrl = "jdbc:mysql://127.0.0.1:3306/?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&useUnicode=true";

        Connection c = null;
        String[] pwdCandidates = {"", pwd};
        for (String p : pwdCandidates) {
            try {
                c = DriverManager.getConnection(serverUrl, "root", p);
                System.out.println("CONNECTED (root, pwd='" + (p.isEmpty() ? "<empty>" : p) + "')");
                break;
            } catch (Exception e) {
                System.out.println("auth fail with pwd=" + (p.isEmpty() ? "<empty>" : p) + " : " + e.getMessage());
            }
        }
        if (c == null) System.exit(3);

        try {
            Statement st = c.createStatement();
            // find database(s) containing both document + document_chunk tables
            ResultSet rs = st.executeQuery("SHOW DATABASES");
            java.util.List<String> candidates = new java.util.ArrayList<>();
            while (rs.next()) {
                String n = rs.getString(1);
                if (n.matches("(?i)(information_schema|mysql|performance_schema|sys)")) continue;
                boolean hasDoc = false, hasChunk = false;
                try (ResultSet r = st.executeQuery("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='" + n + "' AND table_name IN ('document','document_chunk')")) {
                    r.next();
                    int cnt = r.getInt(1);
                    if (cnt >= 2) candidates.add(n);
                }
            }
            System.out.println("Databases with document+document_chunk: " + candidates);
            if (candidates.isEmpty()) {
                // If target db absent entirely, print which target db has tables
                System.out.println("NONE FOUND. Dumping metadata of given db '" + db + "'...");
                try (ResultSet r = st.executeQuery("SELECT table_schema, table_name FROM information_schema.tables WHERE table_schema='" + db + "' ORDER BY table_name")) {
                    while (r.next()) System.out.println("  " + r.getString(1) + "." + r.getString(2));
                }
                System.exit(4);
            }
            String useDb = candidates.get(0);
            System.out.println("Using DB: " + useDb);
            st.execute("USE `" + useDb + "`");
            dumpAll(st, useDb, out);
        } finally {
            c.close();
        }
    }

    static void dumpAll(Statement st, String useDb, String out) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("===== USE DB: ").append(useDb).append(" =====\n");
        // tables
        ResultSet rt = st.executeQuery("SHOW TABLES");
        sb.append("\nTABLE LIST:\n");
        while (rt.next()) sb.append(rt.getString(1)).append("\n");

        sb.append("\n===== DOCUMENTS =====\n");
        try (ResultSet rs = st.executeQuery(
                "SELECT id, user_id, knowledge_base_id, pdf_id, original_name, status, chunk_count, title, metadata_source, publication_year FROM document ORDER BY id")) {
            while (rs.next()) {
                sb.append(String.format("doc id=%d userId=%d kbId=%d pdf=%s name=%s status=%s chunks=%d title=%s meta=%s year=%s%n",
                        rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getInt(7), rs.getString(8), rs.getString(9), rs.getString(10)));
            }
        }
        sb.append("\n===== CHUNKS =====\n");
        try (ResultSet rs = st.executeQuery(
                "SELECT id, document_id, chunk_index, page_number, section_path, enabled, status, content FROM document_chunk ORDER BY document_id, chunk_index")) {
            long lastDoc = -1;
            while (rs.next()) {
                long docId = rs.getLong(2);
                if (docId != lastDoc) { sb.append("\n---- chunks for document ").append(docId).append(" ----\n"); lastDoc = docId; }
                sb.append(String.format("[c%d i%d p%d %s %s] ", rs.getLong(1), rs.getInt(3),
                        rs.getObject(4) == null ? -1 : rs.getInt(4), rs.getString(5),
                        rs.getObject(6) != null && rs.getInt(6) == 1 ? "on" : "off"));
                sb.append(rs.getString(8) == null ? "(null)" : rs.getString(8)).append("\n");
            }
        }
        Files.write(Paths.get(out), sb.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("WROTE " + out);
    }
}