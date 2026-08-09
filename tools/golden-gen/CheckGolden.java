import java.sql.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * 校验 golden-set.json 的关键词是否能在 doc16 的启用切块中命中。
 * 三层检查：
 *  A) joined 拼接子串（GenGolden 语义，宽松）
 *  B) 单块子串（评测服务 matches 的语义）
 *  C) 同块全组命中（评测命中必要条件：某块包含该 case 的全部关键词）
 */
public class CheckGolden {
    public static void main(String[] args) throws Exception {
        String jsonPath = args.length > 0 ? args[0] : "src/main/resources/rag-eval/golden-set.json";
        String pwd = args.length > 1 ? args[1] : "123456";
        Long docId = args.length > 2 ? Long.parseLong(args[2]) : 16L;

        List<String> chunkTexts = new ArrayList<>();
        String url = "jdbc:mysql://127.0.0.1:3306/ai_helper?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&useUnicode=true";
        try (Connection c = DriverManager.getConnection(url, "root", pwd);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT content FROM document_chunk WHERE document_id=" + docId + " AND enabled=1 ORDER BY chunk_index")) {
            while (rs.next()) chunkTexts.add(rs.getString(1) == null ? "" : rs.getString(1));
        }
        System.out.println("doc " + docId + " enabled chunks = " + chunkTexts.size());
        if (chunkTexts.isEmpty()) System.exit(5);

        String joined = String.join("\n", chunkTexts);

        String json = new String(Files.readAllBytes(Paths.get(jsonPath)), StandardCharsets.UTF_8);
        // 逐 case 提取 question 与 keywords（JSON 结构固定）
        Pattern caseP = Pattern.compile("\"id\":\\s*\"(q\\d+)\"\\s*,\\s*\"question\":\\s*\"((?:\\\\.|[^\"\\\\])*)\"(.*?)\"expected\":\\s*\\{\\s*\"keywords\":\\s*\\[([^\\]]*)\\]", Pattern.DOTALL);
        Matcher m = caseP.matcher(json);
        int total = 0, failA = 0, failB = 0, failC = 0, missA = 0;
        List<String> problems = new ArrayList<>();
        while (m.find()) {
            total++;
            String id = m.group(1);
            String q = m.group(2).replace("\\\"", "\"").replace("\\\\", "\\");
            List<String> kws = new ArrayList<>();
            for (String k : m.group(4).split(",")) {
                k = k.trim().replaceAll("^\"|\"$", "").replace("\\\"", "\"").replace("\\\\", "\\");
                if (!k.isEmpty()) kws.add(k);
            }
            boolean okA = kws.stream().allMatch(k -> joined.contains(k));
            boolean okB = kws.stream().allMatch(k -> chunkTexts.stream().anyMatch(ct -> ct.contains(k)));
            boolean okC = chunkTexts.stream().anyMatch(ct -> kws.stream().allMatch(k -> ct.contains(k)));
            if (!okA) { failA++; missA++; problems.add(id + " [A拼接都无] " + q + " kws=" + kws); }
            if (!okB) { failB++; problems.add(id + " [B单块缺失] " + q + " kws=" + kws); }
            if (!okC) { failC++; problems.add(id + " [C同块全组不命中] " + q + " kws=" + kws); }
        }
        System.out.println("cases=" + total + " A拼接失败=" + failA + " B单块失败=" + failB + " C同块全组失败=" + failC);
        if (!problems.isEmpty()) {
            System.out.println("--- 问题用例 ---");
            problems.forEach(System.out::println);
        } else {
            System.out.println("全部用例三层校验通过");
        }
    }
}
