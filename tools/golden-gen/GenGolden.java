import java.sql.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * 从真实切块内容生成/校验 golden 数据集：
 *  1) 读 spec.txt（每行: 问题<TAB>关键词1<TAB>关键词2<TAB>关键词3）
 *  2) 连 MySQL(ai_helper)，取 document.id=16 的启用切块
 *  3) 校验每条 keyword 都是至少一个切块内容的子串；失败则报告
 *  4) 全部通过后写出 golden-set.json
 */
public class GenGolden {
    public static void main(String[] args) throws Exception {
        String specPath = args.length > 0 ? args[0] : "spec.txt";
        String outPath = args.length > 1 ? args[1] : "golden-set.json";
        Long docId = args.length > 2 ? Long.parseLong(args[2]) : 16L;
        String pwd = args.length > 3 ? args[3] : "123456";
        int targetCount = args.length > 4 ? Integer.parseInt(args[4]) : 200;

        // 1) read spec
        List<String[]> rows = new ArrayList<>();
        for (String line : Files.readAllLines(Paths.get(specPath), StandardCharsets.UTF_8)) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\t");
            List<String> cols = new ArrayList<>();
            for (int i = 0; i < parts.length; i++) {
                String t = parts[i].trim();
                if (!t.isEmpty()) cols.add(t);
            }
            if (cols.isEmpty()) continue;
            rows.add(cols.toArray(new String[0]));
        }
        if (targetCount > 0 && rows.size() != targetCount) {
            System.out.println("WARN: spec rows=" + rows.size() + " target=" + targetCount);
        }

        // 2) load doc chunks
        List<String> chunkTexts = new ArrayList<>();
        String url = "jdbc:mysql://127.0.0.1:3306/ai_helper?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&useUnicode=true";
        try (Connection c = DriverManager.getConnection(url, "root", pwd);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, content FROM document_chunk WHERE document_id=" + docId + " AND enabled=1 ORDER BY chunk_index")) {
            while (rs.next()) chunkTexts.add(rs.getString(2) == null ? "" : rs.getString(2));
        }
        if (chunkTexts.isEmpty()) {
            System.err.println("FATAL: no enabled chunks for document " + docId);
            System.exit(5);
        }
        System.out.println("doc " + docId + " enabled chunks = " + chunkTexts.size());

        List<String> corpus = new ArrayList<>(chunkTexts);
        // also allow cross-chunk concatenation check fallback: join with space
        String joined = String.join("\n", chunkTexts);

        // 3) verify + build
        int fail = 0;
        StringBuilder json = new StringBuilder();
        json.append("{\n  \"name\": \"sample-traffic-congestion\",\n");
        json.append("  \"scope\": { \"type\": \"DOCUMENT\", \"documentId\": ").append(docId).append(" },\n");
        json.append("  \"cases\": [\n");
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            String q = r[0];
            List<String> kws = new ArrayList<>();
            for (int j = 1; j < r.length; j++) kws.add(r[j]);
            List<String> missing = new ArrayList<>();
            for (String kw : kws) {
                boolean ok = joined.contains(kw);
                if (!ok) missing.add(kw);
            }
            if (!missing.isEmpty()) {
                fail++;
                System.out.println("[MISS] q" + String.format("%03d", i + 1) + " 问题=" + q + " 缺失关键词=" + missing);
                continue;
            }
            // C 层校验：评测命中条件是"某一块同时包含该 case 的全部关键词"（ODL 折行
            // 会让词跨行断裂、跨块拼接的 joined.contains 校验不出单块 miss——见 q055 教训）
            boolean sameChunk = chunkTexts.stream().anyMatch(ct -> kws.stream().allMatch(ct::contains));
            if (!sameChunk) {
                fail++;
                System.out.println("[SAME-CHUNK-MISS] q" + String.format("%03d", i + 1) + " 问题=" + q
                        + " 关键词=" + kws + " 无单块同时包含全部关键词，请换成同一块内的连续子串");
                continue;
            }
            json.append("    {\n");
            json.append("      \"id\": \"").append(String.format("q%03d", i + 1)).append("\",\n");
            json.append("      \"question\": \"").append(jsonEsc(q)).append("\",\n");
            json.append("      \"expected\": { \"keywords\": [");
            for (int j = 0; j < kws.size(); j++) {
                if (j > 0) json.append(", ");
                json.append("\"").append(jsonEsc(kws.get(j))).append("\"");
            }
            json.append("] }\n");
            json.append("    }").append(i == rows.size() - 1 ? "" : ",").append("\n");
        }
        json.append("  ]\n}\n");

        if (fail > 0) {
            System.out.println("RESULT: " + fail + " cases have missing keywords, NOT writing file.");
            System.exit(2);
        }
        int written = rows.size();
        if (targetCount > 0 && written != targetCount) {
            System.out.println("RESULT: wrote " + written + " but target=" + targetCount + ", trim not performed.");
        }
        Files.write(Paths.get(outPath), json.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println("OK: wrote " + written + " cases to " + outPath + ", all keywords verified as substrings.");
    }

    private static String jsonEsc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "").replace("\n", "\\n");
    }
}